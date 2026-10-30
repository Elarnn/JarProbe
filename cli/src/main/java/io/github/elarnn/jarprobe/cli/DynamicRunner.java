package io.github.elarnn.jarprobe.cli;

import io.github.elarnn.jarprobe.core.Finding;
import io.github.elarnn.jarprobe.core.FindingJson;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.jar.Attributes;
import java.util.jar.JarFile;
import java.util.jar.Manifest;

/**
 * Runs the jar under inspection in a separate JVM under the agent and collects its findings.
 * This is not a sandbox: the agent only observes, the code runs with the user's privileges.
 *
 * Run folder: agent.jar, events.jsonl (agent findings), output.log (program output) and cwd -
 * the program's working folder, where the agent writes dumps of classes defined at runtime.
 */
final class DynamicRunner {

    private static final String AGENT_RESOURCE = "/jarprobe/agent.jar";
    private static final String DUMPS_DIR = "jarprobe-dumps";
    private static final long KILL_WAIT_SECONDS = 5;

    /** dumpsDir - classes defined at runtime, for static analysis; null if there was no run. */
    record Result(ScanReport.Run run, List<Finding> findings, Path dumpsDir) {

        static Result skipped(String reason) {
            return new Result(new ScanReport.Run(false, reason, null, false, 0, null), List.of(), null);
        }
    }

    private final Path workRoot;

    /** @param workRoot where to create the run folder; null - the system temp folder */
    DynamicRunner(Path workRoot) {
        this.workRoot = workRoot;
    }

    Result run(Path target, Duration timeout) throws IOException, InterruptedException {
        if (mainClass(target) == null) {
            return Result.skipped("в манифесте нет Main-Class — jar не запускается командой java -jar "
                    + "(моды Fabric/Forge запускаются только внутри своего загрузчика)");
        }
        Path workDir = workRoot == null
                ? Files.createTempDirectory("jarprobe-run-")
                : Files.createTempDirectory(workRoot, "jarprobe-run-");
        Path programDir = Files.createDirectories(workDir.resolve("cwd"));
        Path agent = extractAgent(workDir);
        Path events = workDir.resolve("events.jsonl");
        Path log = workDir.resolve("output.log");

        long start = System.nanoTime();
        Process process = new ProcessBuilder(javaExecutable(),
                "-javaagent:" + agent + "=output=" + events,
                "-jar", target.toAbsolutePath().toString())
                .directory(programDir.toFile())
                .redirectErrorStream(true)
                .redirectOutput(log.toFile())
                .start();
        // Empty stdin: a program waiting for input gets end of stream at once and does not hang until the timeout.
        process.getOutputStream().close();
        boolean finished = process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS);
        if (!finished) {
            // Descendants first: processes the program managed to start must not be left alive.
            process.descendants().forEach(ProcessHandle::destroyForcibly);
            process.destroyForcibly();
            process.waitFor(KILL_WAIT_SECONDS, TimeUnit.SECONDS);
        }
        long durationMillis = Duration.ofNanos(System.nanoTime() - start).toMillis();

        ScanReport.Run run = new ScanReport.Run(true, null, finished ? process.exitValue() : null, !finished,
                durationMillis, workDir.toAbsolutePath().toString());
        return new Result(run, readEvents(events), programDir.resolve(DUMPS_DIR));
    }

    /**
     * Agent findings line by line. If the process is killed mid-write, the last line may be
     * truncated - we skip it; an error on any other line means a corrupted file.
     */
    private static List<Finding> readEvents(Path events) throws IOException {
        if (!Files.exists(events)) {
            return List.of();
        }
        List<String> lines = Files.readAllLines(events, StandardCharsets.UTF_8);
        List<Finding> findings = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).isBlank()) {
                continue;
            }
            try {
                findings.add(FindingJson.fromJson(lines.get(i)));
            } catch (IOException e) {
                if (i < lines.size() - 1) {
                    throw new IOException(events + ":" + (i + 1) + ": некорректная находка агента", e);
                }
            }
        }
        return findings;
    }

    private static String mainClass(Path target) throws IOException {
        try (JarFile jar = new JarFile(target.toFile())) {
            Manifest manifest = jar.getManifest();
            return manifest == null ? null : manifest.getMainAttributes().getValue(Attributes.Name.MAIN_CLASS);
        }
    }

    private static Path extractAgent(Path workDir) throws IOException {
        Path agent = workDir.resolve("agent.jar");
        try (InputStream in = DynamicRunner.class.getResourceAsStream(AGENT_RESOURCE)) {
            if (in == null) {
                throw new IOException("Нет встроенного агента " + AGENT_RESOURCE + " — scanner.jar собран неправильно");
            }
            Files.copy(in, agent);
        }
        return agent;
    }

    /** The same JVM the scanner runs in: the agent is built for it. */
    private static String javaExecutable() {
        boolean windows = System.getProperty("os.name").toLowerCase(Locale.ROOT).startsWith("windows");
        return Path.of(System.getProperty("java.home"), "bin", windows ? "java.exe" : "java").toString();
    }
}
