package io.github.elarnn.jarprobe.cli;

import io.github.elarnn.jarprobe.cli.fixtures.FakeDocker;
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
import java.util.List;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Stage 18: the run in the Docker sandbox. Docker here is FakeDocker - no real Docker, no network, the jar itself is
 * never started; what is checked is what JarProbe asks Docker for and what the report says.
 */
class DockerSandboxTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(30);
    private static final String IMAGE_ID = "sha256:fedcba9876543210fedcba9876543210";

    @TempDir
    Path tempDir;
    private Path state;
    private Path runs;

    @BeforeEach
    void setUp() throws IOException {
        state = Files.createDirectories(tempDir.resolve("docker"));
        runs = Files.createDirectories(tempDir.resolve("runs"));
    }

    @Test
    void runsTheJarInAnIsolatedContainer() throws Exception {
        Files.writeString(state.resolve("image-id"), IMAGE_ID);
        Finding read = new Finding(Source.DYNAMIC, Category.FILE, RiskLevel.HIGH, "com.example.Stealer", "steal",
                "Чтение FAKE-DISCORD-READ", List.of("path=/home/sandbox/.config/discord/Local Storage/leveldb"));
        Files.writeString(state.resolve("events"), FindingJson.toJson(read) + "\n");

        ScanReport report = scan(runnableJar(), Scan.Options.docker(TIMEOUT, runs, false, false));

        ScanReport.Run run = report.run();
        assertTrue(run.executed(), String.valueOf(run.skippedReason()));
        assertEquals(0, run.exitCode());
        ScanReport.Sandbox sandbox = run.sandbox();
        assertNotNull(sandbox);
        assertFalse(sandbox.refused());
        assertEquals(DockerSandbox.IMAGE, sandbox.source());
        assertEquals(IMAGE_ID, sandbox.sourceId());
        assertEquals("27.3.1", sandbox.version());
        assertTrue(TextReport.render(report).contains("FAKE-DISCORD-READ"), "находка агента из контейнера в отчёте");

        String docker = call("run");
        for (String measure : List.of("--rm", "--pull | never", "--network | none", "--read-only",
                "--tmpfs | /tmp:rw,noexec,nosuid,nodev,size=128m", "--cap-drop | ALL",
                "--security-opt | no-new-privileges", "--user | 65534:65534", "--memory | 1g", "--memory-swap | 1g",
                "--cpus | 2", "--pids-limit | 256", "--ulimit | nofile=1024:1024", "--ipc | none", "--init",
                "--label | jarprobe=sandbox", "| " + DockerSandbox.IMAGE + " |")) {
            assertTrue(docker.contains(measure), measure + " в " + docker);
        }
        for (String forbidden : List.of("--privileged", "--network | host", "--cap-add", "seccomp=unconfined",
                "docker.sock", "--volumes-from", "--pid | host")) {
            assertFalse(docker.contains(forbidden), forbidden + " в " + docker);
        }
        Path workDir = Path.of(run.workDir());
        assertTrue(workDir.startsWith(runs));
        // Only folders of the run are mounted, and the jar and the agent only for reading.
        assertTrue(docker.contains("src=" + workDir.resolve("input") + ",dst=/sandbox/input,readonly"), docker);
        assertTrue(docker.contains("src=" + workDir.resolve("agent") + ",dst=/sandbox/agent,readonly"), docker);
        assertTrue(docker.contains("src=" + workDir.resolve("home") + ",dst=/home/sandbox |"), docker);
        assertEquals(5, docker.split("--mount", -1).length - 1, docker);
        assertTrue(docker.contains("JAVA_TOOL_OPTIONS=-javaagent:/sandbox/agent/agent.jar=output="
                + "/sandbox/events/events.jsonl -Duser.home=/home/sandbox"), docker);
        assertTrue(Files.isRegularFile(workDir.resolve("input").resolve("target.jar")));

        // The container is removed after the run.
        String name = docker.substring(docker.indexOf("--name | ") + "--name | ".length()).split(" ")[0];
        assertTrue(name.startsWith("jarprobe-"), name);
        assertTrue(calls().contains("rm | -f | " + name), String.join("\n", calls()));
        assertFalse(calls().stream().anyMatch(line -> line.startsWith("pull")), "образ уже есть — ничего не скачано");

        String text = TextReport.render(report);
        assertTrue(text.contains(ScanReport.Sandbox.Kind.DOCKER.title()), text);
        assertTrue(text.contains("сети нет"), text);
        assertTrue(text.contains("events/events.jsonl"), text);
        assertTrue(HtmlReport.render(report).contains(ScanReport.Sandbox.Kind.DOCKER.title()));
    }

    @Test
    void theHomeOfTheContainerHoldsOnlyFakeData() throws Exception {
        Files.writeString(state.resolve("image-id"), IMAGE_ID);

        ScanReport report = scan(runnableJar(), Scan.Options.docker(TIMEOUT, runs, false, false));

        Path home = Path.of(report.run().workDir()).resolve("home");
        for (String bait : List.of(".config/discord/Local Storage/leveldb/000005.ldb",
                "AppData/Roaming/discord/Local Storage/leveldb/000005.ldb",
                ".config/google-chrome/Default/Login Data",
                "AppData/Local/Google/Chrome/User Data/Default/Login Data",
                ".mozilla/firefox/jarprobe.default-release/logins.json",
                ".minecraft/launcher_accounts.json", ".ssh/id_ed25519")) {
            Path file = home.resolve(bait);
            assertTrue(Files.isRegularFile(file), bait);
            assertTrue(Files.readString(file, StandardCharsets.UTF_8).contains(FakeHome.MARKER), bait);
        }
        String docker = call("run");
        assertTrue(docker.contains("APPDATA=/home/sandbox/AppData/Roaming"), docker);
        assertTrue(docker.contains("HOME=/home/sandbox"), docker);
    }

    @Test
    void docker_not_running_means_the_jar_is_not_run_anywhere() throws Exception {
        Files.writeString(state.resolve("daemon"), "down");

        ScanReport report = scan(runnableJar(), Scan.Options.docker(TIMEOUT, runs, false, true));

        assertFalse(report.run().executed());
        ScanReport.Sandbox sandbox = report.run().sandbox();
        assertTrue(sandbox.refused());
        assertTrue(sandbox.refusedReason().contains("запустите Docker"), sandbox.refusedReason());
        assertEquals(List.of("version | --format | {{.Server.Version}}|{{.Server.Os}}"), calls());
        try (var left = Files.list(runs)) {
            assertEquals(0, left.count(), "без песочницы нет и папки запуска");
        }
        String text = TextReport.render(report);
        assertTrue(text.contains(ScanReport.Sandbox.Kind.DOCKER.refusedTitle()), text);
        assertTrue(text.contains("Обычный запуск на этой машине не выполнялся"), text);
    }

    @Test
    void tellsTheThreeStatesOfDocker() throws Exception {
        DockerSandbox missing = new DockerSandbox(List.of(List.of(tempDir.resolve("no-docker").toString())),
                DockerSandbox.IMAGE, runs);
        assertEquals(DockerSandbox.State.NOT_FOUND, missing.status().state());

        Files.writeString(state.resolve("daemon"), "denied");
        DockerSandbox.Status denied = fakeDocker().status();
        assertEquals(DockerSandbox.State.NOT_RUNNING, denied.state());
        assertTrue(denied.message().contains("группу docker"), denied.message());

        Files.writeString(state.resolve("daemon"), "windows");
        assertEquals(DockerSandbox.State.WRONG_OS, fakeDocker().status().state());

        Files.writeString(state.resolve("daemon"), "linux");
        DockerSandbox.Status available = fakeDocker().status();
        assertTrue(available.available());
        assertEquals("27.3.1", available.version());
    }

    @Test
    void theNextPlaceIsTriedWhenDockerIsNotOnPath() throws Exception {
        DockerSandbox docker = new DockerSandbox(List.of(List.of(tempDir.resolve("no-docker").toString()),
                fakeCommand()), DockerSandbox.IMAGE, runs);
        assertTrue(docker.status().available());
    }

    @Test
    void theImageIsNotPulledWithoutConsent() throws Exception {
        ScanReport report = scan(runnableJar(), Scan.Options.docker(TIMEOUT, runs, false, false));

        assertFalse(report.run().executed());
        assertTrue(report.run().sandbox().refusedReason().contains("--docker-pull"),
                report.run().sandbox().refusedReason());
        assertFalse(calls().stream().anyMatch(line -> line.startsWith("pull") || line.startsWith("run")),
                String.join("\n", calls()));
    }

    @Test
    void theImageIsPulledWithConsent() throws Exception {
        List<String> details = new java.util.ArrayList<>();
        ScanReport report = Scan.run(runnableJar(), Scan.Options.docker(TIMEOUT, runs, false, false)
                        .withDockerPull(true), phase -> {
                }, details::add, ServerInstaller.official(), fakeDocker());

        assertTrue(report.run().executed(), String.valueOf(report.run().skippedReason()));
        assertTrue(calls().contains("pull | " + DockerSandbox.IMAGE), String.join("\n", calls()));
        assertTrue(details.stream().anyMatch(line -> line.contains("скачивает образ")), details.toString());
    }

    @Test
    void aFailedPullIsReported() throws Exception {
        Files.writeString(state.resolve("pull-fails"), "");

        ScanReport report = scan(runnableJar(), Scan.Options.docker(TIMEOUT, runs, false, true));

        assertFalse(report.run().executed());
        assertTrue(report.run().sandbox().refusedReason().contains("не скачал образ"),
                report.run().sandbox().refusedReason());
        assertFalse(calls().stream().anyMatch(line -> line.startsWith("run")));
    }

    @Test
    void aHangingContainerIsKilledAndRemoved() throws Exception {
        Files.writeString(state.resolve("image-id"), IMAGE_ID);
        Files.writeString(state.resolve("run-hangs"), "");

        ScanReport report = scan(runnableJar(), Scan.Options.docker(Duration.ofSeconds(3), runs, false, false));

        assertTrue(report.run().timedOut());
        assertNull(report.run().exitCode());
        String name = call("run").split("--name \\| ")[1].split(" ")[0];
        assertTrue(calls().contains("kill | " + name), String.join("\n", calls()));
        assertTrue(calls().contains("rm | -f | " + name), String.join("\n", calls()));
    }

    @Test
    void aContainerDockerCouldNotStartIsReported() throws Exception {
        Files.writeString(state.resolve("image-id"), IMAGE_ID);
        Files.writeString(state.resolve("run-125"), "");

        ScanReport report = scan(runnableJar(), Scan.Options.docker(TIMEOUT, runs, false, false));

        assertFalse(report.run().executed());
        assertTrue(report.run().sandbox().refusedReason().contains("invalid mount config"),
                report.run().sandbox().refusedReason());
    }

    @Test
    void aJarWithoutMainClassDoesNotTouchDocker() throws Exception {
        ScanReport report = scan(jar("mod.jar", null), Scan.Options.docker(TIMEOUT, runs, false, true));

        assertFalse(report.run().executed());
        assertTrue(report.run().skippedReason().contains("Main-Class"), report.run().skippedReason());
        assertFalse(Files.exists(state.resolve("calls.txt")), "docker не вызывался");
    }

    @Test
    void aRunFolderWithACommaIsNotMounted() throws Exception {
        Files.writeString(state.resolve("image-id"), IMAGE_ID);
        Path odd = Files.createDirectories(tempDir.resolve("runs,dst=etc"));

        ScanReport report = Scan.run(runnableJar(), Scan.Options.docker(TIMEOUT, odd, false, false), phase -> {
        }, detail -> {
        }, ServerInstaller.official(), new DockerSandbox(List.of(fakeCommand()), DockerSandbox.IMAGE, odd));

        assertFalse(report.run().executed());
        assertTrue(report.run().sandbox().refusedReason().contains("запятую"), report.run().sandbox().refusedReason());
        assertFalse(calls().stream().anyMatch(line -> line.startsWith("run")));
    }

    @Test
    void hideVmReachesTheAgentInTheContainer() throws Exception {
        Files.writeString(state.resolve("image-id"), IMAGE_ID);

        ScanReport report = scan(runnableJar(), Scan.Options.docker(TIMEOUT, runs, true, false));

        assertTrue(report.run().vmHidden());
        assertTrue(call("run").contains("events.jsonl,hideVm=1 "), call("run"));
    }

    @Test
    void theSandboxDoesNotGoWithTheServer() {
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> new Scan.Options(
                TIMEOUT, false, runs, false, true, null, null, false, false, true, false));
    }

    @Test
    void cliChecksTheSandboxFlags() throws Exception {
        String jar = runnableJar().toString();
        assertCliError(List.of("scan", jar, "--sandbox", "docker", "--server"), "не сочетается с --server");
        assertCliError(List.of("scan", jar, "--sandbox", "docker", "--static-only"), "не сочетается с --static-only");
        assertCliError(List.of("scan", jar, "--docker-pull"), "только с --sandbox docker");
        assertCliError(List.of("scan", jar, "--sandbox", "vbox"), "неизвестная песочница vbox");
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

    private ScanReport scan(Path jar, Scan.Options options) throws Exception {
        return Scan.run(jar, options, phase -> {
        }, detail -> {
        }, ServerInstaller.official(), fakeDocker());
    }

    private DockerSandbox fakeDocker() throws Exception {
        return new DockerSandbox(List.of(fakeCommand()), DockerSandbox.IMAGE, runs);
    }

    private List<String> fakeCommand() throws Exception {
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        String classes = Path.of(FakeDocker.class.getProtectionDomain().getCodeSource().getLocation().toURI())
                .toString();
        return List.of(java, "-cp", classes, FakeDocker.class.getName(), state.toString());
    }

    private List<String> calls() throws IOException {
        Path file = state.resolve("calls.txt");
        return Files.exists(file) ? Files.readAllLines(file, StandardCharsets.UTF_8) : List.of();
    }

    /** The one `docker run` call, with " | " between the arguments and one at the end. */
    private String call(String command) throws IOException {
        List<String> found = calls().stream().filter(line -> line.startsWith(command + " | ")).toList();
        assertEquals(1, found.size(), String.join("\n", calls()));
        return found.get(0) + " |";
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
