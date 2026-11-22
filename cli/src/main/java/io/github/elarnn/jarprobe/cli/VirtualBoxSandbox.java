package io.github.elarnn.jarprobe.cli;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Runs the jar under inspection in a throwaway clone of a VirtualBox machine of the user instead of on this machine
 * (stage 19). Neither VirtualBox nor the guest is shipped or installed by JarProbe: the user prepares a machine with
 * Guest Additions, Java 17 or newer and an account, and takes a snapshot of its clean state.
 *
 * Every run makes a linked clone of that snapshot - the user's machine and its snapshot are never changed - and
 * before the clone starts takes away everything that ties it to this machine: every network adapter, the shared
 * folders, the clipboard and drag and drop, USB, the remote display, the serial and parallel ports. Then it reads the
 * settings of the clone again and does not start it unless all of that really took. The clone runs without a window;
 * the jar, the agent and fake personal data go in and the agent's journal comes out through Guest Additions, the only
 * channel left. After the run - normal, on a timeout or a cancelled scan - the clone is powered off and deleted
 * together with its disk.
 *
 * As with Docker, a sandbox that was asked for and is not there - no VirtualBox, no machine, no snapshot, a guest that
 * does not answer - never becomes a run on this machine: the jar is then not started at all and the report says why.
 * The password of the guest is never put on a command line or into the report: VBoxManage reads it from a file of the
 * run folder that only the user may read, and the file is deleted after the run.
 */
public final class VirtualBoxSandbox {

    /** In the guest: folders without spaces, so JAVA_TOOL_OPTIONS needs no quotes. One subfolder per run. */
    static final String WINDOWS_WORK = "C:\\Users\\Public\\jarprobe-run";
    static final String LINUX_WORK = "/tmp/jarprobe-run";
    static final String WINDOWS_SHELL = "C:\\Windows\\System32\\cmd.exe";
    static final String LINUX_SHELL = "/bin/sh";

    /** The oldest VirtualBox whose VBoxManage has the options used here. */
    static final int MIN_VERSION = 7;
    /** The agent of JarProbe is built for Java 17. */
    static final int MIN_JAVA = 17;
    /** How long a cold boot of the guest may take before Guest Additions answer. */
    static final Duration BOOT = Duration.ofMinutes(5);

    static final List<String> MEASURES = List.of(
            "одноразовый связанный клон снимка: ваша машина и снимок не меняются, клон удаляется вместе с диском "
                    + "после прогона, по таймауту и при отмене",
            "все сетевые адаптеры клона отключены — сети нет",
            "общих папок нет, буфер обмена и перетаскивание отключены",
            "USB, удалённый дисплей (VRDE), последовательные и параллельные порты отключены",
            "всё это перепроверено по настройкам клона до его запуска",
            "клон работает без окна; файлы идут только через Guest Additions: внутрь — копия jar, агент и фейковые "
                    + "данные, наружу — только журнал агента и дампы классов");

    private static final Duration QUICK = Duration.ofSeconds(60);
    private static final Duration CLONE = Duration.ofMinutes(5);
    private static final Duration START = Duration.ofMinutes(2);
    private static final Duration COPY = Duration.ofMinutes(2);
    /** VBoxManage itself needs a moment to open the session in the guest and to end it. */
    private static final Duration MARGIN = Duration.ofSeconds(30);
    private static final String DUMPS_DIR = "jarprobe-dumps";
    private static final Pattern VERSION = Pattern.compile("^(\\d+)\\.(\\d+)\\.(\\d+)");
    private static final Pattern JAVA_VERSION = Pattern.compile("version \"(\\d+)(?:\\.(\\d+))?");
    private static final List<String> RUNNING_STATES = List.of("running", "starting", "stopping", "paused",
            "restoring", "saving", "livesnapshotting", "onlinesnapshotting");

    /** What the machine has. */
    public enum State {
        /** No VBoxManage on this machine. */
        NOT_FOUND,
        /** VBoxManage is there and does not answer: a broken install, the driver of VirtualBox not loaded. */
        NOT_WORKING,
        TOO_OLD,
        /** VirtualBox has no machine of this name. */
        NO_MACHINE,
        AVAILABLE
    }

    /**
     * @param version the version of VirtualBox; null - not reached
     * @param message what to tell the user when the sandbox is not available
     */
    public record Status(State state, String version, String message) {

        public boolean available() {
            return state == State.AVAILABLE;
        }
    }

    /**
     * The machine of the user the sandbox clones.
     *
     * @param name     the name or UUID of the machine in VirtualBox
     * @param snapshot its snapshot of the clean state; null - the current snapshot of the machine
     * @param user     the account in the guest the jar runs under
     * @param password its password, may be empty; toString never shows it
     */
    public record Machine(String name, String snapshot, String user, String password) {

        public Machine {
            if (name == null || name.isBlank()) {
                throw new IllegalArgumentException("не задана машина VirtualBox");
            }
            if (user == null || user.isBlank()) {
                throw new IllegalArgumentException("не задан пользователь гостя VirtualBox");
            }
            name = name.strip();
            user = user.strip();
            snapshot = snapshot == null || snapshot.isBlank() ? null : snapshot.strip();
            password = password == null ? "" : password;
            if (password.contains("\n") || password.contains("\r")) {
                throw new IllegalArgumentException("пароль гостя не может содержать перевод строки");
            }
        }

        @Override
        public String toString() {
            return "Machine[name=" + name + ", snapshot=" + snapshot + ", user=" + user + ", password=***]";
        }
    }

    /** How the run went: the result as of any run, and what the sandbox was. */
    record Outcome(DynamicRunner.Result result, ScanReport.Sandbox sandbox) {
    }

    /** The sandbox cannot be used: the jar is not started, the message goes into the report. */
    private static final class Refusal extends Exception {

        Refusal(String message) {
            super(message);
        }
    }

    /** The clone and how to get into it. */
    private record Guest(String vm, String user, Path passwordFile, boolean windows) {

        String separator() {
            return windows ? "\\" : "/";
        }

        String path(String... parts) {
            return String.join(separator(), parts);
        }
    }

    private final List<List<String>> candidates;
    private final Path workRoot;
    private final Duration boot;
    private final Duration pause;
    private List<String> vbox;

    /** The VirtualBox of this machine. */
    public static VirtualBoxSandbox system(Path workRoot) {
        List<List<String>> candidates = new ArrayList<>();
        candidates.add(List.of("VBoxManage"));
        List<String> places = new ArrayList<>();
        // The installer of Windows sets this variable; a window started before the install has the old PATH.
        String installed = System.getenv("VBOX_MSI_INSTALL_PATH");
        if (installed != null && !installed.isBlank()) {
            places.add(installed.strip().replaceAll("[\\\\/]+$", "") + "\\VBoxManage.exe");
        }
        places.addAll(List.of("C:\\Program Files\\Oracle\\VirtualBox\\VBoxManage.exe", "/usr/bin/VBoxManage",
                "/usr/local/bin/VBoxManage", "/Applications/VirtualBox.app/Contents/MacOS/VBoxManage"));
        for (String place : places) {
            try {
                if (Files.isRegularFile(Path.of(place))) {
                    candidates.add(List.of(place));
                }
            } catch (RuntimeException e) {
                // Not a path on this system.
            }
        }
        return new VirtualBoxSandbox(candidates, workRoot, BOOT, Duration.ofSeconds(5));
    }

    /**
     * @param candidates the VBoxManage commands to try, in order; the tests pass a fake one
     * @param workRoot   where the run folder is created; null - the system temp folder
     * @param boot       how long the guest may take to answer after the start
     * @param pause      between the questions to a guest that is not ready yet
     */
    VirtualBoxSandbox(List<List<String>> candidates, Path workRoot, Duration boot, Duration pause) {
        this.candidates = List.copyOf(candidates);
        this.workRoot = workRoot;
        this.boot = boot;
        this.pause = pause;
    }

    /** Whether the machine can be cloned: VirtualBox and the machine are only asked about, nothing is changed. */
    public Status status(Machine machine) throws InterruptedException {
        vbox = null;
        String version = null;
        String failure = null;
        for (List<String> command : candidates) {
            ExternalCommand.Result answer;
            try {
                answer = ExternalCommand.run(command, List.of("--version"), QUICK);
            } catch (IOException e) {
                // Not this one: the next place is tried.
                continue;
            }
            vbox = command;
            version = versionOf(answer.output());
            if (answer.code() != 0 || version == null) {
                failure = ExternalCommand.lastLines(answer.output(), 3);
            }
            break;
        }
        if (vbox == null) {
            return new Status(State.NOT_FOUND, null, "VirtualBox на этой машине не найден (нет команды VBoxManage): "
                    + "установите VirtualBox 7 с virtualbox.org");
        }
        if (failure != null) {
            return new Status(State.NOT_WORKING, null, "VirtualBox установлен, но VBoxManage не отвечает"
                    + (failure.isBlank() ? "" : " (" + failure + ")"));
        }
        if (Integer.parseInt(version.substring(0, version.indexOf('.'))) < MIN_VERSION) {
            return new Status(State.TOO_OLD, version, "VirtualBox " + version + " слишком старый: песочнице нужен "
                    + "VirtualBox " + MIN_VERSION + ".0 или новее");
        }
        try {
            ExternalCommand.Result info = vbox(List.of("showvminfo", machine.name(), "--machinereadable"), QUICK);
            if (info.code() != 0) {
                return new Status(State.NO_MACHINE, version, "В VirtualBox нет машины «" + machine.name() + "» ("
                        + ExternalCommand.lastLines(info.output(), 2) + ")");
            }
        } catch (IOException e) {
            return new Status(State.NOT_WORKING, version, "VBoxManage не отвечает: " + e.getMessage());
        }
        return new Status(State.AVAILABLE, version, null);
    }

    /** "7.1.4" of "7.1.4r165100"; VBoxManage may print warnings before it. */
    static String versionOf(String output) {
        for (String line : output.lines().map(String::strip).toList()) {
            Matcher matcher = VERSION.matcher(line);
            if (matcher.find()) {
                return matcher.group(1) + "." + matcher.group(2) + "." + matcher.group(3);
            }
        }
        return null;
    }

    /**
     * Runs the jar in a clone of the machine.
     *
     * @param detail what is happening now: the clone, the boot of the guest and the copies take a while
     */
    Outcome run(Path target, Duration timeout, boolean hideVm, Machine machine, Consumer<String> detail)
            throws IOException, InterruptedException {
        Status status = status(machine);
        String source = "«" + machine.name() + "»"
                + (machine.snapshot() == null ? "" : ", снимок «" + machine.snapshot() + "»");
        if (!status.available()) {
            return refused(source, status.version(), status.message());
        }
        Map<String, String> base;
        try {
            base = machineInfo(machine.name());
        } catch (Refusal e) {
            return refused(source, status.version(), e.getMessage());
        }
        String snapshot = machine.snapshot() != null ? machine.snapshot() : base.get("CurrentSnapshotName");
        if (snapshot == null || snapshot.isBlank()) {
            return refused(source, status.version(), "У машины «" + machine.name() + "» нет снимков: сделайте "
                    + "снимок чистого состояния гостя (лучше выключенного) — песочница запускает jar в его клоне");
        }
        source = "«" + machine.name() + "», снимок «" + snapshot + "»";
        String osType = base.get("ostype");
        boolean windows = osType != null && osType.toLowerCase(Locale.ROOT).contains("windows");

        Path workDir = workRoot == null
                ? Files.createTempDirectory("jarprobe-run-")
                : Files.createTempDirectory(workRoot, "jarprobe-run-");
        Path input = Files.createDirectories(workDir.resolve("input"));
        Path agentDir = Files.createDirectories(workDir.resolve("agent"));
        Path programDir = Files.createDirectories(workDir.resolve("cwd"));
        Path eventsDir = Files.createDirectories(workDir.resolve("events"));
        Path bait = Files.createDirectories(workDir.resolve("home"));
        Path vmDir = Files.createDirectories(workDir.resolve("vm"));
        // A copy: whatever happens in the guest, the jar the user gave is not touched.
        Files.copy(target, input.resolve("target.jar"), StandardCopyOption.REPLACE_EXISTING);
        AgentJar.extractTo(agentDir);
        FakeHome.create(bait);

        String clone = "jarprobe-" + UUID.randomUUID().toString().substring(0, 12);
        Path password = passwordFile(workDir, machine.password());
        Guest guest = new Guest(clone, machine.user(), password, windows);
        Outcome outcome;
        String leftover;
        try {
            detail.accept("VirtualBox создаёт связанный клон машины " + source);
            ExternalCommand.Result cloned = vbox(List.of("clonevm", machine.name(), "--snapshot", snapshot,
                    "--options", "link", "--name", clone, "--basefolder", vmDir.toAbsolutePath().toString(),
                    "--register"), CLONE);
            if (cloned.code() != 0) {
                throw new Refusal("VirtualBox не создал клон снимка «" + snapshot + "»: "
                        + ExternalCommand.lastLines(cloned.output(), 3));
            }
            List<String> measures = isolate(clone);
            outcome = runInClone(guest, workDir, programDir, eventsDir, bait, timeout, hideVm, detail);
            ScanReport.Sandbox sandbox = new ScanReport.Sandbox(ScanReport.Sandbox.Kind.VIRTUALBOX, source, osType,
                    status.version(), withBait(measures, outcome.sandbox()), null, null);
            outcome = new Outcome(outcome.result(), sandbox);
        } catch (Refusal e) {
            outcome = refused(source, status.version(), e.getMessage());
        } finally {
            leftover = dispose(clone, detail);
            Files.deleteIfExists(password);
        }
        if (leftover != null) {
            outcome = new Outcome(outcome.result(), outcome.sandbox().withLeftover(leftover));
        }
        return outcome;
    }

    /** The measures, and the fake data when it really got into the guest: runInClone passes it in measures. */
    private static List<String> withBait(List<String> measures, ScanReport.Sandbox fromRun) {
        List<String> all = new ArrayList<>(measures);
        all.addAll(fromRun.measures());
        return all;
    }

    /**
     * Takes away from the clone, still powered off, everything that ties it to this machine, and checks it took.
     * Returns the measures in words.
     */
    private List<String> isolate(String clone) throws IOException, InterruptedException, Refusal {
        Map<String, String> info = machineInfo(clone);
        if ("saved".equals(info.get("VMState"))) {
            // A snapshot of a running machine: the clone boots afresh instead of resuming its saved memory.
            vbox(List.of("discardstate", clone), QUICK);
        }
        List<String> modify = new ArrayList<>(List.of("modifyvm", clone));
        for (Map.Entry<String, String> entry : info.entrySet()) {
            String key = entry.getKey();
            if (key.matches("nic\\d+") && !entry.getValue().equals("none")) {
                modify.addAll(List.of("--" + key, "none"));
            } else if (key.matches("(uart|lpt)\\d+") && !entry.getValue().equals("off")) {
                modify.addAll(List.of("--" + key, "off"));
            }
        }
        modify.addAll(List.of("--clipboard-mode", "disabled", "--drag-and-drop", "disabled",
                "--usb-ohci", "off", "--usb-ehci", "off", "--usb-xhci", "off", "--vrde", "off"));
        ExternalCommand.Result modified = vbox(modify, QUICK);
        if (modified.code() != 0) {
            throw new Refusal("VirtualBox не отключил у клона сеть, буфер обмена, USB и порты: "
                    + ExternalCommand.lastLines(modified.output(), 3));
        }
        for (Map.Entry<String, String> entry : info.entrySet()) {
            if (entry.getKey().matches("SharedFolderNameMachineMapping\\d+")) {
                ExternalCommand.Result removed = vbox(List.of("sharedfolder", "remove", clone,
                        "--name", entry.getValue()), QUICK);
                if (removed.code() != 0) {
                    throw new Refusal("VirtualBox не убрал у клона общую папку «" + entry.getValue() + "»: "
                            + ExternalCommand.lastLines(removed.output(), 3));
                }
            }
        }
        List<String> measures = new ArrayList<>(MEASURES);
        // Not about the files and the network of this machine: only said when it worked.
        if (vbox(List.of("modifyvm", clone, "--audio-enabled", "off"), QUICK).code() == 0) {
            measures.add("звук отключён");
        }
        if (vbox(List.of("modifyvm", clone, "--accelerate-3d", "off"), QUICK).code() == 0) {
            measures.add("3D-ускорение отключено");
        }
        verify(clone);
        return measures;
    }

    /** The settings of the clone read again: a channel to this machine left open means no run. */
    private void verify(String clone) throws IOException, InterruptedException, Refusal {
        Map<String, String> info = machineInfo(clone);
        List<String> open = new ArrayList<>();
        if (!info.containsKey("nic1")) {
            // Nothing to check the network adapters by: the same as an adapter left on.
            open.add("сетевые адаптеры (VirtualBox не показал их настройки)");
        }
        for (Map.Entry<String, String> entry : info.entrySet()) {
            String key = entry.getKey();
            String value = entry.getValue();
            if (key.matches("nic\\d+") && !value.equals("none") && !value.equals("null")) {
                open.add("сетевой адаптер " + key + "=" + value);
            } else if (key.matches("(uart|lpt)\\d+") && !value.equals("off")) {
                open.add("порт " + key + "=" + value);
            } else if (key.matches("SharedFolderName(Machine|Transient)Mapping\\d+")) {
                open.add("общая папка «" + value + "»");
            }
        }
        // Names of VBoxManage that may differ between versions: only a value that is there and not off counts.
        Map<String, String> off = new LinkedHashMap<>();
        off.put("clipboard", "disabled");
        off.put("draganddrop", "disabled");
        off.put("vrde", "off");
        off.put("usb", "off");
        off.put("ehci", "off");
        off.put("xhci", "off");
        for (Map.Entry<String, String> entry : off.entrySet()) {
            String value = info.get(entry.getKey());
            if (value != null && !value.equalsIgnoreCase(entry.getValue())) {
                open.add(entry.getKey() + "=" + value);
            }
        }
        if (!open.isEmpty()) {
            throw new Refusal("У клона не отключилось: " + String.join(", ", open) + " — с такой связью с этой "
                    + "машиной jar не запускается");
        }
    }

    /**
     * Starts the clone, waits for its guest, brings in the jar, the agent and the fake data, runs the jar and takes
     * the agent's journal out. The fake data, when it got in, comes back as the only measure of the sandbox here.
     */
    private Outcome runInClone(Guest guest, Path workDir, Path programDir, Path eventsDir, Path bait,
                               Duration timeout, boolean hideVm, Consumer<String> detail)
            throws IOException, InterruptedException, Refusal {
        detail.accept("Запускаю клон без окна");
        ExternalCommand.Result started = vbox(List.of("startvm", guest.vm(), "--type", "headless"), START);
        if (started.code() != 0) {
            String said = ExternalCommand.lastLines(started.output(), 3);
            boolean noVtx = said.contains("VERR_VMX") || said.contains("VERR_SVM") || said.contains("VT-x")
                    || said.contains("AMD-V");
            throw new Refusal("VirtualBox не запустил клон: " + said + (noVtx ? ". Процессору недоступна "
                    + "аппаратная виртуализация: включите VT-x/AMD-V в настройках BIOS/UEFI (а если JarProbe "
                    + "запущен в виртуальной машине — вложенную виртуализацию)" : ""));
        }
        detail.accept("Жду, пока гость загрузится и ответит через Guest Additions");
        String home = waitForGuest(guest);
        String java = findJava(guest);
        checkJava(guest, java);

        detail.accept("Копирую в гостя jar, агент и фейковые данные");
        String work = guest.path(guest.windows() ? WINDOWS_WORK : LINUX_WORK, guest.vm());
        String inputDir = guest.path(work, "input");
        String agentDir = guest.path(work, "agent");
        String events = guest.path(work, "events");
        guestCall(guest, "mkdir", List.of("--parents", inputDir, agentDir, events), "создать в госте папку запуска");
        guestCall(guest, "copyto", List.of("--target-directory", inputDir,
                workDir.resolve("input").resolve("target.jar").toAbsolutePath().toString()), "скопировать jar в гостя");
        guestCall(guest, "copyto", List.of("--target-directory", agentDir,
                workDir.resolve("agent").resolve("agent.jar").toAbsolutePath().toString()), "скопировать агент в гостя");
        List<String> measures = new ArrayList<>();
        if (copyBait(guest, bait, home)) {
            measures.add("в домашней папке гостя (" + home + ") лежали фейковые данные (Discord, браузеры, лаунчер "
                    + "Minecraft, SSH) — попытки их прочитать видны в находках");
        }

        detail.accept("Запускаю jar в госте");
        String agentArgs = "output=" + guest.path(events, "events.jsonl") + ",dumps=" + guest.path(work, DUMPS_DIR)
                + (hideVm ? ",hideVm=1" : "");
        List<String> command = new ArrayList<>(vbox);
        command.addAll(guestControl(guest, "run", List.of("--exe", java,
                "--timeout", String.valueOf(timeout.toMillis()), "--wait-stdout", "--wait-stderr",
                "--putenv", "JAVA_TOOL_OPTIONS=-javaagent:" + guest.path(agentDir, "agent.jar") + "=" + agentArgs,
                "--", "java", "-jar", guest.path(inputDir, "target.jar"))));
        Path log = workDir.resolve("output.log");
        long start = System.nanoTime();
        Process process = new ProcessBuilder(command)
                .directory(workDir.toFile())
                .redirectErrorStream(true)
                .redirectOutput(log.toFile())
                .start();
        process.getOutputStream().close();
        Integer exitCode = null;
        try {
            // VBoxManage stops the guest process at the timeout itself; the margin is for its own session.
            if (process.waitFor(timeout.plus(MARGIN).toMillis(), TimeUnit.MILLISECONDS)) {
                exitCode = process.exitValue();
            }
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly();
            }
        }
        long durationMillis = Duration.ofNanos(System.nanoTime() - start).toMillis();
        boolean timedOut = exitCode == null || durationMillis >= timeout.toMillis();

        detail.accept("Забираю из гостя журнал агента");
        Path eventsFile = eventsDir.resolve("events.jsonl");
        guestQuietly(guest, "copyfrom", List.of("--target-directory", eventsDir.toAbsolutePath().toString(),
                guest.path(events, "events.jsonl")));
        guestQuietly(guest, "copyfrom", List.of("--recursive", "--target-directory",
                programDir.toAbsolutePath().toString(), guest.path(work, DUMPS_DIR)));
        Path dumps = collectDumps(programDir);
        dropLinks(eventsDir);

        ScanReport.Run run = new ScanReport.Run(true, null, timedOut ? null : exitCode, timedOut, durationMillis,
                workDir.toAbsolutePath().toString(), hideVm);
        ScanReport.Sandbox found = new ScanReport.Sandbox(ScanReport.Sandbox.Kind.VIRTUALBOX, null, null, null,
                measures, null, null);
        return new Outcome(new DynamicRunner.Result(run, AgentEvents.read(eventsFile), dumps), found);
    }

    /** Asks the guest for its home folder until Guest Additions answer: that is when the guest is ready. */
    private String waitForGuest(Guest guest) throws IOException, InterruptedException, Refusal {
        long deadline = System.nanoTime() + boot.toNanos();
        int refusedLogons = 0;
        while (true) {
            ExternalCommand.Result probe = guest.windows()
                    ? guestRun(guest, WINDOWS_SHELL, List.of("cmd.exe", "/c", "echo", "%USERPROFILE%"))
                    : guestRun(guest, LINUX_SHELL, List.of("sh", "-c", "echo $HOME"));
            if (probe.code() == 0) {
                return homeOf(guest, probe.output());
            }
            String said = probe.output();
            if (said.contains("VERR_AUTHENTICATION_FAILURE") || said.contains("VERR_ACCOUNT_RESTRICTED")
                    || said.toLowerCase(Locale.ROOT).contains("authentication failed")) {
                // Once may be a guest still starting its services; again and again is the wrong password.
                if (++refusedLogons >= 3) {
                    throw new Refusal("Гость не пустил пользователя «" + guest.user() + "» с этим паролем ("
                            + ExternalCommand.lastLines(said, 2) + "). Windows по умолчанию не пускает так "
                            + "пользователя с пустым паролем — задайте ему пароль");
                }
            } else {
                refusedLogons = 0;
            }
            if (System.nanoTime() > deadline) {
                throw new Refusal("Гость не ответил через Guest Additions за " + boot.toSeconds() + " с ("
                        + ExternalCommand.lastLines(said, 2) + "): в госте должны быть установлены и запущены "
                        + "Guest Additions");
            }
            Thread.sleep(pause.toMillis());
        }
    }

    /** The home folder the guest said; when it said nothing usable - the usual one of the user. */
    private static String homeOf(Guest guest, String output) {
        for (String line : output.lines().map(String::strip).toList()) {
            if (guest.windows() ? line.matches("[A-Za-z]:\\\\[^%]*") : line.startsWith("/")) {
                return line.replaceAll("[\\\\/]+$", "");
            }
        }
        return guest.windows() ? "C:\\Users\\" + guest.user() : "/home/" + guest.user();
    }

    private String findJava(Guest guest) throws IOException, InterruptedException, Refusal {
        ExternalCommand.Result found = guest.windows()
                ? guestRun(guest, WINDOWS_SHELL, List.of("cmd.exe", "/c", "where", "java"))
                : guestRun(guest, LINUX_SHELL, List.of("sh", "-c", "command -v java"));
        for (String line : found.output().lines().map(String::strip).toList()) {
            if (guest.windows() ? line.matches("[A-Za-z]:\\\\.*\\.(?i:exe)") : line.startsWith("/")) {
                return line;
            }
        }
        throw new Refusal("В госте не найдена Java: установите Java " + MIN_JAVA + " или новее так, чтобы java "
                + "была в системном PATH гостя (песочница ищет её командой "
                + (guest.windows() ? "where java" : "command -v java") + ")");
    }

    private void checkJava(Guest guest, String java) throws IOException, InterruptedException, Refusal {
        ExternalCommand.Result answer = guestRun(guest, java, List.of("java", "-version"));
        Matcher matcher = JAVA_VERSION.matcher(answer.output());
        if (!matcher.find()) {
            throw new Refusal("Java гостя " + java + " не сказала свою версию: "
                    + ExternalCommand.lastLines(answer.output(), 2));
        }
        int major = Integer.parseInt(matcher.group(1));
        if (major == 1 && matcher.group(2) != null) {
            major = Integer.parseInt(matcher.group(2));
        }
        if (major < MIN_JAVA) {
            throw new Refusal("В госте Java " + major + " (" + java + "), а агенту JarProbe нужна " + MIN_JAVA
                    + " или новее");
        }
    }

    /**
     * Puts the fake data into the home folder of the guest, under the names of its system. Returns whether all of it
     * got there.
     */
    private boolean copyBait(Guest guest, Path bait, String home) throws IOException, InterruptedException {
        Map<String, List<String>> byFolder = new TreeMap<>();
        try (Stream<Path> files = Files.walk(bait)) {
            for (Path file : files.filter(Files::isRegularFile).sorted().toList()) {
                String relative = bait.relativize(file).toString().replace('\\', '/');
                if (!baitFor(relative, guest.windows())) {
                    continue;
                }
                int slash = relative.lastIndexOf('/');
                String folder = slash < 0 ? home : home + guest.separator()
                        + relative.substring(0, slash).replace("/", guest.separator());
                byFolder.computeIfAbsent(folder, key -> new ArrayList<>()).add(file.toAbsolutePath().toString());
            }
        }
        List<String> mkdir = new ArrayList<>(List.of("--parents"));
        mkdir.addAll(byFolder.keySet());
        if (vbox(guestControl(guest, "mkdir", mkdir), COPY).code() != 0) {
            return false;
        }
        boolean all = true;
        for (Map.Entry<String, List<String>> folder : byFolder.entrySet()) {
            List<String> args = new ArrayList<>(List.of("--target-directory", folder.getKey()));
            args.addAll(folder.getValue());
            all &= vbox(guestControl(guest, "copyto", args), COPY).code() == 0;
        }
        return all;
    }

    /** Windows looks under AppData, the other systems under their dot folders; SSH and the note are everywhere. */
    static boolean baitFor(String relative, boolean windows) {
        boolean windowsPath = relative.startsWith("AppData/");
        return windows ? windowsPath || relative.startsWith(".ssh/") || !relative.contains("/") : !windowsPath;
    }

    /**
     * The dumps of the guest: VBoxManage puts the copied folder into the target one, or only its contents - either
     * way they end up in cwd/jarprobe-dumps. Anything but plain files is dropped.
     */
    private static Path collectDumps(Path programDir) throws IOException {
        Path dumps = Files.createDirectories(programDir.resolve(DUMPS_DIR));
        try (Stream<Path> files = Files.list(programDir)) {
            for (Path file : files.filter(file -> file.getFileName().toString().endsWith(".class")).toList()) {
                Files.move(file, dumps.resolve(file.getFileName()), StandardCopyOption.REPLACE_EXISTING);
            }
        }
        dropLinks(programDir);
        return dumps;
    }

    /** What came from the guest is read as files of this machine: a link there must not point here. */
    private static void dropLinks(Path dir) throws IOException {
        List<Path> links;
        try (Stream<Path> paths = Files.walk(dir)) {
            links = paths.filter(Files::isSymbolicLink).sorted(Comparator.reverseOrder()).toList();
        }
        for (Path link : links) {
            Files.deleteIfExists(link);
        }
    }

    /** guestcontrol of the clone under the guest's user: the password only as the path of its file. */
    private static List<String> guestControl(Guest guest, String subcommand, List<String> args) {
        List<String> full = new ArrayList<>(List.of("guestcontrol", guest.vm(), subcommand,
                "--username", guest.user(), "--passwordfile", guest.passwordFile().toAbsolutePath().toString()));
        full.addAll(args);
        return full;
    }

    /** A short command in the guest: its output and errors come back to VBoxManage. */
    private ExternalCommand.Result guestRun(Guest guest, String exe, List<String> argv)
            throws IOException, InterruptedException {
        List<String> args = new ArrayList<>(List.of("--exe", exe, "--timeout", String.valueOf(QUICK.toMillis()),
                "--wait-stdout", "--wait-stderr", "--"));
        args.addAll(argv);
        return vbox(guestControl(guest, "run", args), QUICK.plus(MARGIN));
    }

    private void guestCall(Guest guest, String subcommand, List<String> args, String what)
            throws IOException, InterruptedException, Refusal {
        ExternalCommand.Result result = vbox(guestControl(guest, subcommand, args), COPY);
        if (result.code() != 0) {
            throw new Refusal("Не удалось " + what + ": " + ExternalCommand.lastLines(result.output(), 3));
        }
    }

    /** A copy out of the guest: a jar that wrote nothing leaves nothing to copy, and that is no failure. */
    private void guestQuietly(Guest guest, String subcommand, List<String> args) throws InterruptedException {
        try {
            vbox(guestControl(guest, subcommand, args), COPY);
        } catch (IOException e) {
            // Nothing was copied: the report is made from what there is.
        }
    }

    /**
     * Powers the clone off and deletes it with its disk. Runs to the end even when the scan was cancelled: the
     * interruption is kept and restored afterwards. Returns the name of the clone if it is still there.
     */
    private String dispose(String clone, Consumer<String> detail) {
        boolean[] interrupted = {Thread.interrupted()};
        try {
            if (!registered(clone, interrupted)) {
                return null;
            }
            detail.accept("Выключаю и удаляю клон");
            cleanup(List.of("controlvm", clone, "poweroff"), interrupted);
            for (int i = 0; i < 30; i++) {
                Optional<String> state = cleanup(List.of("showvminfo", clone, "--machinereadable"), interrupted)
                        .filter(info -> info.code() == 0)
                        .map(info -> parseMachineReadable(info.output()).getOrDefault("VMState", ""));
                if (state.isEmpty() || !RUNNING_STATES.contains(state.get())) {
                    break;
                }
                sleep(interrupted);
            }
            for (int attempt = 0; attempt < 5; attempt++) {
                if (cleanup(List.of("unregistervm", clone, "--delete"), interrupted)
                        .filter(result -> result.code() == 0).isPresent()) {
                    return null;
                }
                sleep(interrupted);
            }
            return registered(clone, interrupted) ? clone : null;
        } finally {
            if (interrupted[0]) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private boolean registered(String clone, boolean[] interrupted) {
        return cleanup(List.of("showvminfo", clone, "--machinereadable"), interrupted)
                .filter(info -> info.code() == 0).isPresent();
    }

    private Optional<ExternalCommand.Result> cleanup(List<String> args, boolean[] interrupted) {
        try {
            return Optional.of(vbox(args, QUICK));
        } catch (InterruptedException e) {
            interrupted[0] = true;
            return Optional.empty();
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    private void sleep(boolean[] interrupted) {
        try {
            Thread.sleep(pause.toMillis());
        } catch (InterruptedException e) {
            interrupted[0] = true;
        }
    }

    private Map<String, String> machineInfo(String machine) throws IOException, InterruptedException, Refusal {
        ExternalCommand.Result info = vbox(List.of("showvminfo", machine, "--machinereadable"), QUICK);
        if (info.code() != 0) {
            throw new Refusal("VirtualBox не показал настройки машины «" + machine + "»: "
                    + ExternalCommand.lastLines(info.output(), 2));
        }
        return parseMachineReadable(info.output());
    }

    /**
     * The key="value" lines of showvminfo --machinereadable; keys with odd characters are in quotes too, and in the
     * values VBoxManage puts a backslash before a backslash and a quote.
     */
    static Map<String, String> parseMachineReadable(String output) {
        Map<String, String> values = new LinkedHashMap<>();
        for (String line : output.lines().toList()) {
            String key;
            int eq;
            if (line.startsWith("\"")) {
                int close = line.indexOf('"', 1);
                if (close < 0 || close + 1 >= line.length() || line.charAt(close + 1) != '=') {
                    continue;
                }
                key = line.substring(1, close);
                eq = close + 1;
            } else {
                eq = line.indexOf('=');
                if (eq <= 0) {
                    continue;
                }
                key = line.substring(0, eq);
            }
            String value = line.substring(eq + 1).strip();
            if (value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
                value = value.substring(1, value.length() - 1).replaceAll("\\\\([\\\\\"])", "$1");
            }
            values.putIfAbsent(key, value);
        }
        return values;
    }

    /** The password for VBoxManage --passwordfile: a file only the user may read, without a line break. */
    private static Path passwordFile(Path workDir, String password) throws IOException {
        Path file = workDir.resolve("guest-password");
        try {
            Files.createFile(file, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        } catch (UnsupportedOperationException e) {
            // Windows: the run folder lies in the profile of the user, which only they may read.
            Files.createFile(file);
        }
        Files.writeString(file, password, StandardCharsets.UTF_8);
        return file;
    }

    private ExternalCommand.Result vbox(List<String> args, Duration timeout) throws IOException, InterruptedException {
        return ExternalCommand.run(vbox, args, timeout);
    }

    private Outcome refused(String source, String version, String reason) {
        DynamicRunner.Result result = DynamicRunner.Result.skipped(
                "была запрошена песочница VirtualBox, а она недоступна");
        return new Outcome(result, ScanReport.Sandbox.refused(ScanReport.Sandbox.Kind.VIRTUALBOX, source, version,
                reason));
    }
}
