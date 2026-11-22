package io.github.elarnn.jarprobe.cli;

import io.github.elarnn.jarprobe.cli.fixtures.FakeVBoxManage;
import io.github.elarnn.jarprobe.cli.fixtures.Sleeper;
import io.github.elarnn.jarprobe.cli.loader.install.ServerInstaller;
import io.github.elarnn.jarprobe.core.Category;
import io.github.elarnn.jarprobe.core.Finding;
import io.github.elarnn.jarprobe.core.FindingJson;
import io.github.elarnn.jarprobe.core.RiskLevel;
import io.github.elarnn.jarprobe.core.Source;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Stage 19: the run in a clone of a VirtualBox machine. VirtualBox here is FakeVBoxManage - no real VirtualBox, no
 * machine, no guest, the jar itself is never started; what is checked is what JarProbe asks VirtualBox for, in which
 * order, and what the report says.
 */
class VirtualBoxSandboxTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(30);
    private static final String PASSWORD = "s3cret-Pa55";
    private static final VirtualBoxSandbox.Machine MACHINE =
            new VirtualBoxSandbox.Machine("Sandbox", null, "tester", PASSWORD);

    @TempDir
    Path tempDir;
    private Path state;
    private Path runs;

    @BeforeEach
    void setUp() throws IOException {
        state = Files.createDirectories(tempDir.resolve("vbox"));
        runs = Files.createDirectories(tempDir.resolve("runs"));
        Files.writeString(state.resolve("password"), PASSWORD);
    }

    @Test
    void runsTheJarInAnIsolatedCloneAndDeletesIt() throws Exception {
        machine("Sandbox", "Windows11_64", true);
        Finding read = new Finding(Source.DYNAMIC, Category.FILE, RiskLevel.HIGH, "com.example.Stealer", "steal",
                "Чтение FAKE-DISCORD-READ", List.of("path=C:\\Users\\tester\\AppData\\Roaming\\discord"));
        Files.writeString(state.resolve("events"), FindingJson.toJson(read) + "\n");

        ScanReport report = scan(runnableJar(), Scan.Options.virtualBox(TIMEOUT, runs, false, MACHINE));

        ScanReport.Run run = report.run();
        assertTrue(run.executed(), String.valueOf(run.skippedReason()) + " " + run.sandbox());
        assertEquals(0, run.exitCode());
        assertFalse(run.timedOut());
        ScanReport.Sandbox sandbox = run.sandbox();
        assertNotNull(sandbox);
        assertFalse(sandbox.refused(), sandbox.refusedReason());
        assertEquals(ScanReport.Sandbox.Kind.VIRTUALBOX, sandbox.kind());
        assertEquals("«Sandbox», снимок «clean»", sandbox.source());
        assertEquals("Windows11_64", sandbox.sourceId());
        assertEquals("7.1.4", sandbox.version());
        assertNull(sandbox.leftover());
        assertTrue(TextReport.render(report).contains("FAKE-DISCORD-READ"), "находка агента из гостя в отчёте");

        // A linked clone of the snapshot; the machine of the user itself is never changed or started.
        String clone = cloneName();
        assertTrue(clone.matches("jarprobe-[0-9a-f-]{12}"), clone);
        String cloned = call("clonevm");
        assertTrue(cloned.startsWith("clonevm | Sandbox | --snapshot | clean | --options | link | --name | " + clone
                + " | --basefolder | " + Path.of(run.workDir()).resolve("vm") + " | --register |"), cloned);
        for (String line : calls()) {
            assertFalse(line.matches("(modifyvm|startvm|controlvm|unregistervm|sharedfolder \\| remove) \\| Sandbox .*"),
                    line);
        }

        // Every channel to this machine is taken away before the start, and that is checked again.
        String modify = calls().stream().filter(line -> line.startsWith("modifyvm | " + clone + " | --nic"))
                .findFirst().orElseThrow() + " |";
        for (String measure : List.of("--nic1 | none", "--uart1 | off", "--clipboard-mode | disabled",
                "--drag-and-drop | disabled", "--usb-ohci | off", "--usb-ehci | off", "--usb-xhci | off",
                "--vrde | off")) {
            assertTrue(modify.contains(measure), measure + " в " + modify);
        }
        assertFalse(modify.contains("--nic2"), "уже выключенный адаптер не трогается");
        int removed = index("sharedfolder | remove | " + clone + " | --name | share");
        int started = index("startvm | " + clone + " | --type | headless");
        int verified = lastIndexBefore("showvminfo | " + clone + " | --machinereadable", started);
        assertTrue(index("modifyvm | " + clone + " | --nic") < verified && removed < verified && verified < started,
                String.join("\n", calls()));
        assertTrue(sandbox.measures().contains("звук отключён"), sandbox.measures().toString());
        assertTrue(sandbox.measures().contains("3D-ускорение отключено"), sandbox.measures().toString());

        // The jar and the agent go into a folder of the run in the guest; the agent writes its journal there.
        String work = "C:\\Users\\Public\\jarprobe-run\\" + clone;
        String jarRun = calls().stream().filter(line -> line.contains(" | run | ") && line.contains("-jar"))
                .findFirst().orElseThrow() + " |";
        assertTrue(jarRun.contains("--exe | C:\\Program Files\\Java\\jdk-21\\bin\\java.exe | --timeout | 30000 |"),
                jarRun);
        assertTrue(jarRun.contains("--putenv | JAVA_TOOL_OPTIONS=-javaagent:" + work + "\\agent\\agent.jar=output="
                + work + "\\events\\events.jsonl,dumps=" + work + "\\jarprobe-dumps | -- | java | -jar | " + work
                + "\\input\\target.jar |"), jarRun);
        assertTrue(Files.isRegularFile(Path.of(run.workDir()).resolve("input").resolve("target.jar")));

        // After the run the clone is powered off and deleted with its disk.
        assertTrue(index("controlvm | " + clone + " | poweroff") > index(jarRun.substring(0, jarRun.length() - 2)));
        assertTrue(calls().contains("unregistervm | " + clone + " | --delete"), String.join("\n", calls()));
        assertFalse(Files.exists(state.resolve("vm-" + clone + ".txt")), "клон остался зарегистрирован");

        String text = TextReport.render(report);
        assertTrue(text.contains(ScanReport.Sandbox.Kind.VIRTUALBOX.title()), text);
        assertTrue(text.contains("сетевые адаптеры клона отключены"), text);
        assertTrue(text.contains(ScanReport.Sandbox.VM_NOTE), text);
        assertTrue(HtmlReport.render(report).contains(ScanReport.Sandbox.Kind.VIRTUALBOX.title()));
    }

    @Test
    void thePasswordNeverGoesOntoTheCommandLineAndItsFileIsDeleted() throws Exception {
        machine("Sandbox", "Windows11_64", true);

        ScanReport report = scan(runnableJar(), Scan.Options.virtualBox(TIMEOUT, runs, false, MACHINE));

        assertTrue(report.run().executed(), String.valueOf(report.run().sandbox()));
        String calls = Files.readString(state.resolve("calls.txt"));
        assertFalse(calls.contains(PASSWORD), calls);
        Path passwordFile = Path.of(report.run().workDir()).resolve("guest-password");
        assertTrue(calls.contains("--passwordfile | " + passwordFile.toAbsolutePath()), calls);
        assertFalse(Files.exists(passwordFile), "файл пароля остался после прогона");
        assertFalse(TextReport.render(report).contains(PASSWORD));
        Path json = tempDir.resolve("report.json");
        JsonReport.write(report, json);
        assertFalse(Files.readString(json, StandardCharsets.UTF_8).contains(PASSWORD));
        assertFalse(MACHINE.toString().contains(PASSWORD));
    }

    @Test
    void aWindowsGuestGetsTheFakeDataUnderItsOwnNames() throws Exception {
        machine("Sandbox", "Windows11_64", true);

        ScanReport report = scan(runnableJar(), Scan.Options.virtualBox(TIMEOUT, runs, false, MACHINE));

        Path home = state.resolve("guest/C/Users/tester");
        for (String bait : List.of("AppData/Roaming/discord/Local Storage/leveldb/000005.ldb",
                "AppData/Local/Google/Chrome/User Data/Default/Login Data",
                "AppData/Roaming/Mozilla/Firefox/Profiles/jarprobe.default-release/logins.json",
                "AppData/Roaming/.minecraft/launcher_accounts.json", ".ssh/id_ed25519", "README-JARPROBE.txt")) {
            Path file = home.resolve(bait);
            assertTrue(Files.isRegularFile(file), bait);
        }
        assertTrue(Files.readString(home.resolve("AppData/Roaming/discord/Local Storage/leveldb/000005.ldb"))
                .contains(FakeHome.MARKER));
        assertFalse(Files.exists(home.resolve(".config")), "пути Linux в гостя Windows не нужны");
        assertTrue(report.run().sandbox().measures().stream().anyMatch(measure -> measure.contains("фейковые данные")
                && measure.contains("C:\\Users\\tester")), report.run().sandbox().measures().toString());
    }

    @Test
    void aLinuxGuestGetsItsOwnPathsAndFakeData() throws Exception {
        machine("Sandbox", "Ubuntu_64", true);

        ScanReport report = scan(runnableJar(), Scan.Options.virtualBox(TIMEOUT, runs, true, MACHINE));

        assertTrue(report.run().executed(), String.valueOf(report.run().sandbox()));
        String work = "/tmp/jarprobe-run/" + cloneName();
        String jarRun = calls().stream().filter(line -> line.contains(" | run | ") && line.contains("-jar"))
                .findFirst().orElseThrow();
        assertTrue(jarRun.contains("--exe | /usr/bin/java |"), jarRun);
        assertTrue(jarRun.contains("JAVA_TOOL_OPTIONS=-javaagent:" + work + "/agent/agent.jar=output=" + work
                + "/events/events.jsonl,dumps=" + work + "/jarprobe-dumps,hideVm=1 | -- | java | -jar | " + work
                + "/input/target.jar"), jarRun);
        assertTrue(report.run().vmHidden());
        Path home = state.resolve("guest/home/tester");
        assertTrue(Files.isRegularFile(home.resolve(".config/discord/Local Storage/leveldb/000005.ldb")));
        assertTrue(Files.isRegularFile(home.resolve(".minecraft/launcher_accounts.json")));
        assertFalse(Files.exists(home.resolve("AppData")), "пути Windows в гостя Linux не нужны");
    }

    @Test
    void theDumpsOfTheGuestAreBroughtOutAndScanned() throws Exception {
        machine("Sandbox", "Windows11_64", true);
        try (InputStream bytes = Sleeper.class.getClassLoader()
                .getResourceAsStream(Sleeper.class.getName().replace('.', '/') + ".class")) {
            Files.write(state.resolve("dump.class"), bytes.readAllBytes());
        }

        ScanReport report = scan(runnableJar(), Scan.Options.virtualBox(TIMEOUT, runs, false, MACHINE));

        Path dumps = Path.of(report.run().workDir()).resolve("cwd").resolve("jarprobe-dumps");
        assertTrue(Files.isRegularFile(dumps.resolve("Dumped.class")), "дамп из гостя не забран");
    }

    @Test
    void aNetworkAdapterThatStaysOnMeansNoStart() throws Exception {
        machine("Sandbox", "Windows11_64", true);
        Files.writeString(state.resolve("nic-sticks"), "");

        ScanReport report = scan(runnableJar(), Scan.Options.virtualBox(TIMEOUT, runs, false, MACHINE));

        assertFalse(report.run().executed());
        ScanReport.Sandbox sandbox = report.run().sandbox();
        assertTrue(sandbox.refused());
        assertTrue(sandbox.refusedReason().contains("сетевой адаптер nic1=nat"), sandbox.refusedReason());
        assertFalse(calls().stream().anyMatch(line -> line.startsWith("startvm")), String.join("\n", calls()));
        assertTrue(calls().contains("unregistervm | " + cloneName() + " | --delete"), "клон не удалён");
        String text = TextReport.render(report);
        assertTrue(text.contains(ScanReport.Sandbox.Kind.VIRTUALBOX.refusedTitle()), text);
        assertTrue(text.contains("Обычный запуск на этой машине не выполнялся"), text);
    }

    @Test
    void settingsThatCannotBeChangedMeanNoStart() throws Exception {
        machine("Sandbox", "Windows11_64", true);
        Files.writeString(state.resolve("modifyvm-fails"), "");

        ScanReport report = scan(runnableJar(), Scan.Options.virtualBox(TIMEOUT, runs, false, MACHINE));

        assertFalse(report.run().executed());
        assertTrue(report.run().sandbox().refusedReason().contains("не отключил"),
                report.run().sandbox().refusedReason());
        assertFalse(calls().stream().anyMatch(line -> line.startsWith("startvm")));
        assertTrue(calls().contains("unregistervm | " + cloneName() + " | --delete"));
    }

    @Test
    void aSnapshotOfARunningMachineBootsAfreshInTheClone() throws Exception {
        machine("Sandbox", "Windows11_64", true);
        Files.writeString(state.resolve("saved-snapshot"), "");

        ScanReport report = scan(runnableJar(), Scan.Options.virtualBox(TIMEOUT, runs, false, MACHINE));

        assertTrue(report.run().executed(), String.valueOf(report.run().sandbox()));
        String clone = cloneName();
        assertTrue(index("discardstate | " + clone) < index("modifyvm | " + clone + " | --nic"),
                String.join("\n", calls()));
    }

    @Test
    void aHangingJarIsStoppedAndTheCloneDeleted() throws Exception {
        machine("Sandbox", "Windows11_64", true);
        Files.writeString(state.resolve("run-hangs"), "");

        ScanReport report = scan(runnableJar(), Scan.Options.virtualBox(Duration.ofSeconds(2), runs, false, MACHINE));

        assertTrue(report.run().executed());
        assertTrue(report.run().timedOut());
        assertNull(report.run().exitCode());
        String clone = cloneName();
        assertTrue(calls().contains("controlvm | " + clone + " | poweroff"), String.join("\n", calls()));
        assertTrue(calls().contains("unregistervm | " + clone + " | --delete"), String.join("\n", calls()));
    }

    @Test
    void aCloneThatCannotBeDeletedIsReported() throws Exception {
        machine("Sandbox", "Windows11_64", true);
        Files.writeString(state.resolve("unregister-fails"), "");

        ScanReport report = scan(runnableJar(), Scan.Options.virtualBox(TIMEOUT, runs, false, MACHINE));

        String clone = cloneName();
        assertEquals(clone, report.run().sandbox().leftover());
        assertTrue(calls().stream().filter(line -> line.equals("unregistervm | " + clone + " | --delete")).count() > 1,
                "удаление не повторялось");
        String text = TextReport.render(report);
        assertTrue(text.contains("удалить не удалось"), text);
        assertTrue(text.contains("VBoxManage unregistervm " + clone + " --delete"), text);
    }

    @Test
    void noVirtualBoxMeansTheJarIsNotRunAnywhere() throws Exception {
        VirtualBoxSandbox missing = new VirtualBoxSandbox(List.of(List.of(tempDir.resolve("no-vbox").toString())),
                runs, Duration.ofSeconds(30), Duration.ofMillis(10));

        ScanReport report = scan(runnableJar(), Scan.Options.virtualBox(TIMEOUT, runs, false, MACHINE), missing);

        assertFalse(report.run().executed());
        assertTrue(report.run().skippedReason().contains("песочница VirtualBox"), report.run().skippedReason());
        assertTrue(report.run().sandbox().refusedReason().contains("VirtualBox на этой машине не найден"),
                report.run().sandbox().refusedReason());
        try (Stream<Path> left = Files.list(runs)) {
            assertEquals(0, left.count(), "без песочницы нет и папки запуска");
        }
        assertEquals(VirtualBoxSandbox.State.NOT_FOUND, missing.status(MACHINE).state());
    }

    @Test
    void theNextPlaceIsTriedWhenVBoxManageIsNotOnPath() throws Exception {
        machine("Sandbox", "Windows11_64", true);
        VirtualBoxSandbox vbox = new VirtualBoxSandbox(List.of(List.of(tempDir.resolve("no-vbox").toString()),
                fakeCommand()), runs, Duration.ofSeconds(30), Duration.ofMillis(10));
        assertTrue(vbox.status(MACHINE).available());
    }

    @Test
    void tooOldVirtualBoxIsRefused() throws Exception {
        machine("Sandbox", "Windows11_64", true);
        Files.writeString(state.resolve("version"), "6.1.50r161033");

        VirtualBoxSandbox.Status status = fakeVirtualBox().status(MACHINE);

        assertEquals(VirtualBoxSandbox.State.TOO_OLD, status.state());
        assertEquals("6.1.50", status.version());
        assertTrue(status.message().contains("7.0 или новее"), status.message());
    }

    @Test
    void aMissingMachineOrSnapshotIsRefused() throws Exception {
        machine("Sandbox", "Windows11_64", true);
        machine("Bare", "Windows11_64", false);

        VirtualBoxSandbox.Status missing = fakeVirtualBox().status(
                new VirtualBoxSandbox.Machine("Nope", null, "tester", PASSWORD));
        assertEquals(VirtualBoxSandbox.State.NO_MACHINE, missing.state());
        assertTrue(missing.message().contains("«Nope»"), missing.message());

        ScanReport bare = scan(runnableJar(), Scan.Options.virtualBox(TIMEOUT, runs, false,
                new VirtualBoxSandbox.Machine("Bare", null, "tester", PASSWORD)));
        assertTrue(bare.run().sandbox().refusedReason().contains("нет снимков"), bare.run().sandbox().refusedReason());

        ScanReport other = scan(runnableJar(), Scan.Options.virtualBox(TIMEOUT, runs, false,
                new VirtualBoxSandbox.Machine("Sandbox", "other", "tester", PASSWORD)));
        assertTrue(other.run().sandbox().refusedReason().contains("не создал клон снимка «other»"),
                other.run().sandbox().refusedReason());
        assertFalse(calls().stream().anyMatch(line -> line.startsWith("startvm")));
    }

    @Test
    void aGuestWithoutJavaIsRefused() throws Exception {
        machine("Sandbox", "Windows11_64", true);
        Files.writeString(state.resolve("no-java"), "");

        ScanReport report = scan(runnableJar(), Scan.Options.virtualBox(TIMEOUT, runs, false, MACHINE));

        assertFalse(report.run().executed());
        assertTrue(report.run().sandbox().refusedReason().contains("не найдена Java"),
                report.run().sandbox().refusedReason());
        assertTrue(calls().contains("unregistervm | " + cloneName() + " | --delete"));
    }

    @Test
    void anOldJavaOfTheGuestIsRefused() throws Exception {
        machine("Sandbox", "Windows11_64", true);
        Files.writeString(state.resolve("java-version"), "java version \"1.8.0_401\"");

        ScanReport report = scan(runnableJar(), Scan.Options.virtualBox(TIMEOUT, runs, false, MACHINE));

        assertFalse(report.run().executed());
        assertTrue(report.run().sandbox().refusedReason().contains("В госте Java 8"),
                report.run().sandbox().refusedReason());
    }

    @Test
    void aWrongPasswordIsRefusedAfterAFewTries() throws Exception {
        machine("Sandbox", "Windows11_64", true);

        ScanReport report = scan(runnableJar(), Scan.Options.virtualBox(TIMEOUT, runs, false,
                new VirtualBoxSandbox.Machine("Sandbox", null, "tester", "wrong")));

        assertFalse(report.run().executed());
        assertTrue(report.run().sandbox().refusedReason().contains("не пустил пользователя «tester»"),
                report.run().sandbox().refusedReason());
        assertEquals(3, calls().stream().filter(line -> line.contains(" | run | ")).count());
        assertTrue(calls().contains("unregistervm | " + cloneName() + " | --delete"));
    }

    @Test
    void theGuestIsAwaitedUntilGuestAdditionsAnswer() throws Exception {
        machine("Sandbox", "Windows11_64", true);
        Files.writeString(state.resolve("not-ready"), "3");

        ScanReport report = scan(runnableJar(), Scan.Options.virtualBox(TIMEOUT, runs, false, MACHINE));

        assertTrue(report.run().executed(), String.valueOf(report.run().sandbox()));
    }

    @Test
    void aGuestThatNeverAnswersIsRefused() throws Exception {
        machine("Sandbox", "Windows11_64", true);
        Files.writeString(state.resolve("not-ready"), "1000");
        VirtualBoxSandbox vbox = new VirtualBoxSandbox(List.of(fakeCommand()), runs, Duration.ofSeconds(2),
                Duration.ofMillis(10));

        ScanReport report = scan(runnableJar(), Scan.Options.virtualBox(TIMEOUT, runs, false, MACHINE), vbox);

        assertFalse(report.run().executed());
        assertTrue(report.run().sandbox().refusedReason().contains("Guest Additions"),
                report.run().sandbox().refusedReason());
        assertTrue(calls().contains("unregistervm | " + cloneName() + " | --delete"));
    }

    @Test
    void noHardwareVirtualizationIsExplained() throws Exception {
        machine("Sandbox", "Windows11_64", true);
        Files.writeString(state.resolve("start-fails"), "");

        ScanReport report = scan(runnableJar(), Scan.Options.virtualBox(TIMEOUT, runs, false, MACHINE));

        assertFalse(report.run().executed());
        assertTrue(report.run().sandbox().refusedReason().contains("вложенную виртуализацию"),
                report.run().sandbox().refusedReason());
        assertTrue(calls().contains("unregistervm | " + cloneName() + " | --delete"));
    }

    @Test
    void aJarWithoutMainClassDoesNotTouchVirtualBox() throws Exception {
        ScanReport report = scan(jar("mod.jar", null), Scan.Options.virtualBox(TIMEOUT, runs, false, MACHINE));

        assertFalse(report.run().executed());
        assertTrue(report.run().skippedReason().contains("Main-Class"), report.run().skippedReason());
        assertFalse(Files.exists(state.resolve("calls.txt")), "VBoxManage не вызывался");
    }

    @Test
    void readsTheMachineReadableSettings() {
        Map<String, String> info = VirtualBoxSandbox.parseMachineReadable("""
                name="Win 11"
                nic1="nat"
                "SATA-0-0"="C:\\\\VMs\\\\disk.vdi"
                cpus=2
                broken line
                """);
        assertEquals("Win 11", info.get("name"));
        assertEquals("nat", info.get("nic1"));
        assertEquals("C:\\VMs\\disk.vdi", info.get("SATA-0-0"), "VBoxManage удваивает обратные слэши");
        assertEquals("2", info.get("cpus"));
        assertEquals(4, info.size());
        assertEquals("7.1.4", VirtualBoxSandbox.versionOf("WARNING: something\n7.1.4r165100\n"));
        assertNull(VirtualBoxSandbox.versionOf("VBoxManage: error: no driver"));
    }

    @Test
    void theMachineChecksItsFields() {
        assertThrows(IllegalArgumentException.class, () -> new VirtualBoxSandbox.Machine(" ", null, "u", ""));
        assertThrows(IllegalArgumentException.class, () -> new VirtualBoxSandbox.Machine("vm", null, "", ""));
        assertThrows(IllegalArgumentException.class, () -> new VirtualBoxSandbox.Machine("vm", null, "u", "a\nb"));
        VirtualBoxSandbox.Machine machine = new VirtualBoxSandbox.Machine(" vm ", " ", " u ", null);
        assertEquals("vm", machine.name());
        assertNull(machine.snapshot());
        assertEquals("u", machine.user());
        assertEquals("", machine.password());
    }

    @Test
    void onlyOneWayOfRunningAtATime() {
        assertThrows(IllegalArgumentException.class, () -> new Scan.Options(TIMEOUT, false, runs, false, true, null,
                null, false, false, false, false, MACHINE));
        assertThrows(IllegalArgumentException.class, () -> new Scan.Options(TIMEOUT, false, runs, false, false, null,
                null, false, false, true, false, MACHINE));
        assertNull(Scan.Options.virtualBox(TIMEOUT, runs, false, MACHINE).withInstall(true).virtualBox());
    }

    @Test
    void cliChecksTheVirtualBoxFlags() throws Exception {
        String jar = runnableJar().toString();
        assertCliError(List.of("scan", jar, "--sandbox", "virtualbox", "--vbox-user", "u"), "нужны --vbox-vm и --vbox-user");
        assertCliError(List.of("scan", jar, "--sandbox", "virtualbox", "--vbox-vm", "vm"), "нужны --vbox-vm и --vbox-user");
        assertCliError(List.of("scan", jar, "--vbox-vm", "vm", "--vbox-user", "u"), "только с --sandbox virtualbox");
        assertCliError(List.of("scan", jar, "--sandbox", "virtualbox", "--vbox-vm", "vm", "--vbox-user", "u",
                "--server"), "не сочетается с --server");
        assertCliError(List.of("scan", jar, "--sandbox", "virtualbox", "--vbox-vm", "vm", "--vbox-user", "u",
                "--static-only"), "не сочетается с --static-only");
        assertCliError(List.of("scan", jar, "--sandbox", "virtualbox", "--vbox-vm", "vm", "--vbox-user", "u",
                "--docker-pull"), "только с --sandbox docker");
        assertCliError(List.of("scan", jar, "--sandbox", "virtualbox", "--sandbox", "docker", "--vbox-vm", "vm",
                "--vbox-user", "u"), "одну песочницу");
        assertCliError(List.of("scan", jar, "--sandbox", "virtualbox", "--vbox-vm", "vm", "--vbox-user", "u",
                "--vbox-password-file", tempDir.resolve("no-such-file").toString()), "не удалось прочитать файл пароля");
        assertCliError(List.of("scan", jar, "--sandbox", "hyperv"), "есть docker и virtualbox");
    }

    private void assertCliError(List<String> args, String expected) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int code = Main.run(args.toArray(String[]::new), new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8));
        String said = err.toString(StandardCharsets.UTF_8);
        assertEquals(1, code, said);
        assertTrue(said.contains(expected), said);
        assertFalse(Files.exists(state.resolve("calls.txt")));
    }

    /**
     * A registered machine as showvminfo shows it: a network adapter on, a serial port, a shared folder, the clipboard
     * and USB on - everything the sandbox must take away from its clone.
     */
    private void machine(String name, String osType, boolean withSnapshot) throws IOException {
        List<String> lines = new ArrayList<>(List.of("name=\"" + name + "\"", "ostype=\"" + osType + "\"",
                "UUID=\"0b7f3c1e-1111-2222-3333-444455556666\"", "VMState=\"poweroff\"", "cpus=2",
                "\"SATA-0-0\"=\"C:\\\\VMs\\\\" + name + ".vdi\"", "nic1=\"nat\"", "nic2=\"none\"", "nic3=\"none\"",
                "nic4=\"none\"", "uart1=\"0x03f8,4\"", "uart2=\"off\"", "lpt1=\"off\"",
                "clipboard=\"bidirectional\"", "draganddrop=\"bidirectional\"", "vrde=\"on\"", "usb=\"on\"",
                "ehci=\"on\"", "xhci=\"off\"", "SharedFolderNameMachineMapping1=\"share\"",
                "SharedFolderPathMachineMapping1=\"C:\\\\host\\\\share\""));
        if (withSnapshot) {
            lines.addAll(List.of("SnapshotName=\"clean\"", "SnapshotUUID=\"aaaa\"", "CurrentSnapshotName=\"clean\"",
                    "CurrentSnapshotUUID=\"aaaa\""));
        }
        Files.write(state.resolve("vm-" + name + ".txt"), lines, StandardCharsets.UTF_8);
    }

    private ScanReport scan(Path jar, Scan.Options options) throws Exception {
        return scan(jar, options, fakeVirtualBox());
    }

    private ScanReport scan(Path jar, Scan.Options options, VirtualBoxSandbox vbox) throws Exception {
        return Scan.run(jar, options, phase -> {
        }, detail -> {
        }, ServerInstaller.official(), new DockerSandbox(List.of(), DockerSandbox.IMAGE, runs), vbox);
    }

    private VirtualBoxSandbox fakeVirtualBox() throws Exception {
        return new VirtualBoxSandbox(List.of(fakeCommand()), runs, Duration.ofSeconds(30), Duration.ofMillis(10));
    }

    private List<String> fakeCommand() throws Exception {
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        String classes = Path.of(FakeVBoxManage.class.getProtectionDomain().getCodeSource().getLocation().toURI())
                .toString();
        // Dozens of calls per run: a JVM that starts faster.
        return List.of(java, "-XX:TieredStopAtLevel=1", "-XX:+UseSerialGC", "-cp", classes,
                FakeVBoxManage.class.getName(), state.toString());
    }

    private List<String> calls() throws IOException {
        Path file = state.resolve("calls.txt");
        return Files.exists(file) ? Files.readAllLines(file, StandardCharsets.UTF_8) : List.of();
    }

    /** The one call of this command, with " | " between the arguments and one at the end. */
    private String call(String command) throws IOException {
        List<String> found = calls().stream().filter(line -> line.startsWith(command + " | ")).toList();
        assertEquals(1, found.size(), String.join("\n", calls()));
        return found.get(0) + " |";
    }

    private String cloneName() throws IOException {
        String cloned = call("clonevm");
        return cloned.split("--name \\| ")[1].split(" ")[0];
    }

    private int index(String prefix) throws IOException {
        List<String> calls = calls();
        for (int i = 0; i < calls.size(); i++) {
            if (calls.get(i).startsWith(prefix)) {
                return i;
            }
        }
        throw new AssertionError("нет вызова " + prefix + " в\n" + String.join("\n", calls));
    }

    private int lastIndexBefore(String prefix, int before) throws IOException {
        List<String> calls = calls();
        for (int i = before - 1; i >= 0; i--) {
            if (calls.get(i).startsWith(prefix)) {
                return i;
            }
        }
        throw new AssertionError("нет вызова " + prefix + " до " + before);
    }

    private Path runnableJar() throws IOException {
        return jar("app.jar", Sleeper.class.getName());
    }

    private Path jar(String fileName, String mainClass) throws IOException {
        Manifest manifest = new Manifest();
        manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        if (mainClass != null) {
            manifest.getMainAttributes().put(Attributes.Name.MAIN_CLASS, mainClass);
        }
        Path jar = tempDir.resolve(fileName);
        String classFile = Sleeper.class.getName().replace('.', '/') + ".class";
        try (OutputStream file = Files.newOutputStream(jar);
             JarOutputStream out = new JarOutputStream(file, manifest);
             InputStream classBytes = Sleeper.class.getClassLoader().getResourceAsStream(classFile)) {
            out.putNextEntry(new JarEntry(classFile));
            classBytes.transferTo(out);
            out.closeEntry();
        }
        return jar;
    }
}
