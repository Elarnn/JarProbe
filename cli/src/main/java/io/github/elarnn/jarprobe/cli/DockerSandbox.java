package io.github.elarnn.jarprobe.cli;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Runs the jar under inspection inside a Docker container instead of on this machine (stage 18). Docker is not
 * shipped and not installed by JarProbe: it is used when the user has it, and found the usual way - the docker
 * command of PATH, or the place its installer puts it.
 *
 * What the container gets: no network at all, a read-only system with /tmp in memory where nothing can be started,
 * no capabilities and no way to gain privileges, an unprivileged user, limits on memory, processors, processes and
 * open files. Only the copy of the jar and the agent (read-only), the working folder, the folder of the agent's
 * journal and a home folder with fake personal data are mounted - all of them inside the run folder. The container
 * is removed after the run, by force on a timeout or a cancelled scan.
 *
 * A sandbox that was asked for and is not there - Docker not installed, not running, no image - never becomes a run
 * on this machine: the jar is then not started at all and the report says why.
 *
 * The image is a fixed official one (Eclipse Temurin of Docker Hub), never a name from the input or the jar. If the
 * local Docker does not have it, it is pulled only when the user allowed it (--docker-pull, the dialog of the window).
 * The container is always started with --pull never, so Docker never downloads anything by itself.
 */
public final class DockerSandbox {

    /** The official image of Eclipse Temurin: Java 21, the agent of JarProbe needs 17 and newer. */
    public static final String IMAGE = "eclipse-temurin:21-jre";

    /** Inside the container: where everything lies. */
    static final String SANDBOX = "/sandbox";
    static final String HOME = "/home/sandbox";
    /** nobody:nogroup - a user without any rights in the image. */
    static final String USER = "65534:65534";

    static final List<String> MEASURES = List.of(
            "сети нет (--network none)",
            "система только для чтения (--read-only), /tmp в памяти без права запускать файлы",
            "все привилегии ядра сняты (--cap-drop ALL), повышение прав запрещено (no-new-privileges)",
            "непривилегированный пользователь " + USER + " (nobody)",
            "лимиты: память 1 ГБ без подкачки, 2 процессора, до 256 процессов, 1024 открытых файла",
            "смонтированы только копия jar и агент (только чтение), рабочая папка, журнал агента и фейковая "
                    + "домашняя папка — всё внутри папки запуска",
            "контейнер удаляется после прогона, по таймауту и при отмене — принудительно");

    private static final Duration QUICK = Duration.ofSeconds(30);
    private static final Duration PULL = Duration.ofMinutes(20);
    private static final String DUMPS_DIR = "jarprobe-dumps";
    /** Docker itself failed to create or start the container: the jar never ran. */
    private static final int DOCKER_FAILED = 125;

    /** What the machine has. */
    public enum State {
        /** No docker command on this machine. */
        NOT_FOUND,
        /** The command is there, the engine does not answer: Docker Desktop is not started, or no rights. */
        NOT_RUNNING,
        /** The engine runs Windows containers: the image of Linux does not start there. */
        WRONG_OS,
        AVAILABLE
    }

    /**
     * @param version the version of the engine; null - not reached
     * @param message what to tell the user when Docker is not available
     */
    public record Status(State state, String version, String message) {

        public boolean available() {
            return state == State.AVAILABLE;
        }
    }

    /** How the run went: the result as of any run, and what the sandbox was. */
    record Outcome(DynamicRunner.Result result, ScanReport.Sandbox sandbox) {
    }

    private final List<List<String>> candidates;
    private final String image;
    private final Path workRoot;
    private List<String> docker;

    /** The Docker of this machine. */
    public static DockerSandbox system(Path workRoot) {
        List<List<String>> candidates = new ArrayList<>();
        candidates.add(List.of("docker"));
        // A window started before Docker was installed has the old PATH; the installers put the command here.
        for (String path : List.of("C:\\Program Files\\Docker\\Docker\\resources\\bin\\docker.exe",
                "/usr/local/bin/docker", "/opt/homebrew/bin/docker",
                "/Applications/Docker.app/Contents/Resources/bin/docker")) {
            if (Files.isRegularFile(Path.of(path))) {
                candidates.add(List.of(path));
            }
        }
        return new DockerSandbox(candidates, IMAGE, workRoot);
    }

    /**
     * @param candidates the docker commands to try, in order; the tests pass a fake one
     * @param image      the image; anything but {@link #IMAGE} only in the tests
     * @param workRoot   where the run folder is created; null - the system temp folder
     */
    DockerSandbox(List<List<String>> candidates, String image, Path workRoot) {
        this.candidates = List.copyOf(candidates);
        this.image = image;
        this.workRoot = workRoot;
    }

    /** Whether Docker can be used now: only `docker version` is asked, nothing is started. */
    public Status status() throws InterruptedException {
        String failure = null;
        for (List<String> command : candidates) {
            Exec version;
            try {
                version = exec(command, List.of("version", "--format", "{{.Server.Version}}|{{.Server.Os}}"), QUICK);
            } catch (IOException e) {
                // Not this one: the next place is tried.
                continue;
            }
            docker = command;
            String[] answer = version.output().strip().split("\\|");
            if (version.code() == 0 && answer.length == 2 && !answer[0].isBlank()) {
                if (!answer[1].strip().equalsIgnoreCase("linux")) {
                    return new Status(State.WRONG_OS, answer[0].strip(), "Docker " + answer[0].strip()
                            + " работает с контейнерами " + answer[1].strip() + ", а песочнице нужны Linux-контейнеры: "
                            + "переключите Docker Desktop на Linux-контейнеры (Switch to Linux containers)");
                }
                return new Status(State.AVAILABLE, answer[0].strip(), null);
            }
            failure = lastLines(version.output(), 3);
            break;
        }
        if (docker == null) {
            return new Status(State.NOT_FOUND, null, "Docker на этой машине не найден (нет команды docker): "
                    + "установите Docker Desktop (Windows, macOS) или Docker Engine (Linux)");
        }
        String said = failure == null || failure.isBlank() ? "" : " (" + failure + ")";
        String hint = failure != null && failure.toLowerCase(Locale.ROOT).contains("permission denied")
                ? "у пользователя нет прав на Docker: добавьте его в группу docker"
                : "запустите Docker Desktop (или службу docker) и дождитесь, пока он будет готов";
        return new Status(State.NOT_RUNNING, null, "Docker установлен, но не отвечает: " + hint + said);
    }

    /** The id of the image in the local Docker; empty - it is not there. Asks {@link #status()} first if needed. */
    public Optional<String> imageId() throws InterruptedException {
        if (docker == null && !status().available()) {
            return Optional.empty();
        }
        try {
            Exec inspect = exec(docker, List.of("image", "inspect", "--format", "{{.Id}}", image), QUICK);
            String id = inspect.output().strip();
            return inspect.code() == 0 && !id.isEmpty() && !id.contains("\n") ? Optional.of(id) : Optional.empty();
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    public String image() {
        return image;
    }

    /**
     * Runs the jar in the container.
     *
     * @param pullAllowed the user allowed Docker to download the image; false - a missing image is not pulled
     * @param detail      what is happening now: the pull of the image takes minutes
     */
    Outcome run(Path target, Duration timeout, boolean hideVm, boolean pullAllowed, Consumer<String> detail)
            throws IOException, InterruptedException {
        Status status = status();
        if (!status.available()) {
            return refused(null, status.message());
        }
        Optional<String> id = imageId();
        if (id.isEmpty()) {
            if (!pullAllowed) {
                return refused(status.version(), "Образа " + image + " в Docker нет. JarProbe скачивает его только с "
                        + "вашего согласия: флаг --docker-pull (в окне — согласие в диалоге перед проверкой). Docker "
                        + "скачает официальный образ Eclipse Temurin с Docker Hub, около 100 МБ");
            }
            detail.accept("Docker скачивает образ " + image + " с Docker Hub");
            Exec pull = exec(docker, List.of("pull", image), PULL, line -> detail.accept("Docker: " + line));
            id = imageId();
            if (pull.code() != 0 || id.isEmpty()) {
                return refused(status.version(), "Docker не скачал образ " + image + ": "
                        + lastLines(pull.output(), 3));
            }
        }

        Path workDir = workRoot == null
                ? Files.createTempDirectory("jarprobe-run-")
                : Files.createTempDirectory(workRoot, "jarprobe-run-");
        Path input = Files.createDirectories(workDir.resolve("input"));
        Path agentDir = Files.createDirectories(workDir.resolve("agent"));
        Path programDir = Files.createDirectories(workDir.resolve("cwd"));
        Path eventsDir = Files.createDirectories(workDir.resolve("events"));
        Path home = Files.createDirectories(workDir.resolve("home"));
        // A copy: whatever happens in the container, the jar the user gave is not touched.
        Files.copy(target, input.resolve("target.jar"), StandardCopyOption.REPLACE_EXISTING);
        AgentJar.extractTo(agentDir);
        FakeHome.create(home);
        for (Path writable : List.of(programDir, eventsDir, home)) {
            openForSandbox(writable);
        }
        Path log = workDir.resolve("output.log");
        Path events = eventsDir.resolve("events.jsonl");
        String name = "jarprobe-" + UUID.randomUUID().toString().substring(0, 12);

        List<String> command;
        try {
            command = new ArrayList<>(docker);
            command.addAll(runArguments(name, input, agentDir, programDir, eventsDir, home, hideVm));
        } catch (IllegalArgumentException e) {
            return refused(status.version(), e.getMessage());
        }
        long start = System.nanoTime();
        Process process = new ProcessBuilder(command)
                .directory(workDir.toFile())
                .redirectErrorStream(true)
                .redirectOutput(log.toFile())
                .start();
        process.getOutputStream().close();
        boolean timedOut = false;
        Integer exitCode = null;
        try {
            if (process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
                exitCode = process.exitValue();
            } else {
                timedOut = true;
            }
        } finally {
            // A timeout, a cancelled scan or a normal end: the container must not stay alive.
            if (exitCode == null) {
                quietly(List.of("kill", name));
            }
            quietly(List.of("rm", "-f", name));
            if (process.isAlive()) {
                process.destroyForcibly();
            }
        }
        long durationMillis = Duration.ofNanos(System.nanoTime() - start).toMillis();
        if (exitCode != null && exitCode == DOCKER_FAILED && !Files.exists(events)) {
            return refused(status.version(), "Docker не смог запустить контейнер: "
                    + lastLines(Files.readString(log, StandardCharsets.UTF_8), 3));
        }
        ScanReport.Run run = new ScanReport.Run(true, null, exitCode, timedOut, durationMillis,
                workDir.toAbsolutePath().toString(), hideVm);
        ScanReport.Sandbox sandbox = new ScanReport.Sandbox(image, id.get(), status.version(), MEASURES, null);
        return new Outcome(new DynamicRunner.Result(run, AgentEvents.read(events), programDir.resolve(DUMPS_DIR)),
                sandbox);
    }

    /** Everything after `docker`: the isolation of the container is all here. */
    List<String> runArguments(String name, Path input, Path agentDir, Path programDir, Path eventsDir, Path home,
                              boolean hideVm) {
        String agentArgs = "output=" + SANDBOX + "/events/events.jsonl" + (hideVm ? ",hideVm=1" : "");
        List<String> args = new ArrayList<>(List.of(
                "run", "--rm", "--name", name, "--label", "jarprobe=sandbox",
                // Docker downloads nothing by itself: the image is pulled only with the user's consent, above.
                "--pull", "never",
                "--network", "none",
                "--read-only",
                "--tmpfs", "/tmp:rw,noexec,nosuid,nodev,size=128m",
                "--cap-drop", "ALL",
                "--security-opt", "no-new-privileges",
                "--user", USER,
                "--memory", "1g", "--memory-swap", "1g",
                "--cpus", "2",
                "--pids-limit", "256",
                "--ulimit", "nofile=1024:1024",
                "--ipc", "none",
                "--init",
                "--hostname", "sandbox",
                "--workdir", SANDBOX + "/cwd",
                "--mount", mount(input, SANDBOX + "/input", true),
                "--mount", mount(agentDir, SANDBOX + "/agent", true),
                "--mount", mount(programDir, SANDBOX + "/cwd", false),
                "--mount", mount(eventsDir, SANDBOX + "/events", false),
                "--mount", mount(home, HOME, false),
                "--env", "HOME=" + HOME,
                "--env", "USER=player",
                // A program written for Windows looks there; the fake data lies under the same names.
                "--env", "APPDATA=" + HOME + "/AppData/Roaming",
                "--env", "LOCALAPPDATA=" + HOME + "/AppData/Local",
                "--env", "USERPROFILE=" + HOME,
                "--env", "JAVA_TOOL_OPTIONS=-javaagent:" + SANDBOX + "/agent/agent.jar=" + agentArgs
                        + " -Duser.home=" + HOME,
                // The files the program makes must stay removable by the user on the machine.
                "--entrypoint", "/bin/sh",
                image,
                "-c", "umask 0000; exec java -jar " + SANDBOX + "/input/target.jar"));
        return args;
    }

    /** --mount reads its value as CSV: a comma or a quote in the path would change what is mounted. */
    private static String mount(Path source, String destination, boolean readOnly) {
        String path = source.toAbsolutePath().toString();
        if (path.contains(",") || path.contains("\"") || path.contains("\n")) {
            throw new IllegalArgumentException("Путь папки запуска " + path + " содержит запятую или кавычку: Docker "
                    + "прочитал бы его иначе, поэтому песочница не запускается — задайте другую папку запуска");
        }
        return "type=bind,src=" + path + ",dst=" + destination + (readOnly ? ",readonly" : "");
    }

    /** On Linux and macOS the user of the container is not the owner of the run folder: it may write there. */
    private static void openForSandbox(Path dir) throws IOException {
        try (var paths = Files.walk(dir)) {
            for (Path path : paths.toList()) {
                try {
                    Files.setPosixFilePermissions(path, PosixFilePermissions.fromString(
                            Files.isDirectory(path) ? "rwxrwxrwx" : "rw-rw-rw-"));
                } catch (UnsupportedOperationException e) {
                    // Windows: Docker Desktop gives the container access to the folder itself.
                    return;
                }
            }
        }
    }

    private Outcome refused(String version, String reason) {
        DynamicRunner.Result result = DynamicRunner.Result.skipped("была запрошена песочница Docker, а она недоступна");
        return new Outcome(result, ScanReport.Sandbox.refused(image, version, reason));
    }

    private void quietly(List<String> args) throws InterruptedException {
        try {
            exec(docker, args, QUICK);
        } catch (IOException e) {
            // Docker went away: there is nothing left to stop.
        }
    }

    record Exec(int code, String output) {
    }

    private static Exec exec(List<String> command, List<String> args, Duration timeout)
            throws IOException, InterruptedException {
        return exec(command, args, timeout, line -> { });
    }

    /** Runs a docker command and reads what it says; one that hangs is stopped after the timeout. */
    private static Exec exec(List<String> command, List<String> args, Duration timeout, Consumer<String> lines)
            throws IOException, InterruptedException {
        List<String> full = new ArrayList<>(command);
        full.addAll(args);
        Process process = new ProcessBuilder(full).redirectErrorStream(true).start();
        process.getOutputStream().close();
        StringBuilder output = new StringBuilder();
        Thread reader = Thread.ofVirtual().start(() -> {
            try (BufferedReader in = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                for (String line = in.readLine(); line != null; line = in.readLine()) {
                    synchronized (output) {
                        output.append(line).append('\n');
                    }
                    if (!line.isBlank()) {
                        lines.accept(line.strip());
                    }
                }
            } catch (IOException e) {
                // The process ended or was stopped: what was read is enough.
            }
        });
        try {
            if (!process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
                process.destroyForcibly();
                reader.join(1000);
                synchronized (output) {
                    return new Exec(-1, output + "\n(docker не ответил за " + timeout.toSeconds() + " с)");
                }
            }
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly();
            }
        }
        reader.join(5000);
        synchronized (output) {
            return new Exec(process.exitValue(), output.toString());
        }
    }

    private static String lastLines(String text, int count) {
        List<String> lines = text.lines().map(String::strip).filter(line -> !line.isEmpty()).toList();
        return String.join(" ", lines.subList(Math.max(0, lines.size() - count), lines.size()));
    }

    /**
     * The home folder of the container: fake personal data under the names stealers look for. Nothing of the real
     * machine is copied - every file is made here and says that it is fake.
     */
    static final class FakeHome {

        static final String MARKER = "JARPROBE-FAKE";

        private FakeHome() {
        }

        static void create(Path home) throws IOException {
            String token = MARKER + "-DISCORD-TOKEN-not-a-real-token";
            write(home, ".config/discord/Local Storage/leveldb/000005.ldb", "_https://discord.com\u0000token\"" + token + "\"");
            write(home, "AppData/Roaming/discord/Local Storage/leveldb/000005.ldb", "_https://discord.com\u0000token\"" + token + "\"");
            write(home, ".config/google-chrome/Default/Login Data", MARKER + " fake Chromium login database");
            write(home, ".config/google-chrome/Local State", "{\"os_crypt\":{\"encrypted_key\":\"" + MARKER + "\"}}");
            write(home, "AppData/Local/Google/Chrome/User Data/Default/Login Data", MARKER + " fake Chromium login database");
            write(home, "AppData/Local/Google/Chrome/User Data/Local State", "{\"os_crypt\":{\"encrypted_key\":\"" + MARKER + "\"}}");
            write(home, ".mozilla/firefox/jarprobe.default-release/logins.json", "{\"logins\":[],\"note\":\"" + MARKER + "\"}");
            write(home, ".minecraft/launcher_accounts.json", "{\"accounts\":{},\"note\":\"" + MARKER + "\"}");
            write(home, "AppData/Roaming/.minecraft/launcher_accounts.json", "{\"accounts\":{},\"note\":\"" + MARKER + "\"}");
            write(home, ".ssh/id_ed25519", "-----BEGIN " + MARKER + " KEY-----\nnot a key\n-----END " + MARKER + " KEY-----\n");
            write(home, "README-JARPROBE.txt", "Это фейковая домашняя папка песочницы JarProbe: все файлы здесь "
                    + "поддельные, настоящих данных в ней нет.\n");
        }

        private static void write(Path home, String relative, String content) throws IOException {
            Path file = home.resolve(relative);
            Files.createDirectories(file.getParent());
            Files.writeString(file, content, StandardCharsets.UTF_8);
        }
    }
}
