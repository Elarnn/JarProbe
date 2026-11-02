package io.github.elarnn.jarprobe.cli;

import io.github.elarnn.jarprobe.core.Finding;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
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
        return run(target, timeout, 0);
    }

    /**
     * @param timeShiftMillis time shift for the run (stage 8): code waiting for a future date fires;
     *                        0 - an ordinary run. With a shift the findings are marked as forced execution.
     */
    Result run(Path target, Duration timeout, long timeShiftMillis) throws IOException, InterruptedException {
        if (mainClass(target) == null) {
            return Result.skipped("в манифесте нет Main-Class — jar не запускается командой java -jar "
                    + "(моды Fabric/Forge запускаются только внутри своего загрузчика)");
        }
        Path workDir = workRoot == null
                ? Files.createTempDirectory("jarprobe-run-")
                : Files.createTempDirectory(workRoot, "jarprobe-run-");
        Path programDir = Files.createDirectories(workDir.resolve("cwd"));
        Path agent = AgentJar.extractTo(workDir);
        Path events = workDir.resolve("events.jsonl");
        Path log = workDir.resolve("output.log");

        String agentArgs = "output=" + events.toAbsolutePath();
        if (timeShiftMillis != 0) {
            agentArgs += ",timeShift=" + timeShiftMillis;
        }
        long start = System.nanoTime();
        Process process = new ProcessBuilder(JavaExecutable.path(),
                "-javaagent:" + agent + "=" + agentArgs,
                "-jar", target.toAbsolutePath().toString())
                .directory(programDir.toFile())
                .redirectErrorStream(true)
                .redirectOutput(log.toFile())
                .start();
        // Empty stdin: a program waiting for input gets end of stream at once and does not hang until the timeout.
        process.getOutputStream().close();
        boolean finished;
        try {
            finished = process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            // The scan was cancelled (for example from the GUI): the launched program must not be left alive.
            kill(process);
            throw e;
        }
        if (!finished) {
            kill(process);
        }
        long durationMillis = Duration.ofNanos(System.nanoTime() - start).toMillis();

        ScanReport.Run run = new ScanReport.Run(true, null, finished ? process.exitValue() : null, !finished,
                durationMillis, workDir.toAbsolutePath().toString());
        return new Result(run, AgentEvents.read(events), programDir.resolve(DUMPS_DIR));
    }

    private static void kill(Process process) throws InterruptedException {
        // Descendants first: processes the program managed to start must not be left alive.
        process.descendants().forEach(ProcessHandle::destroyForcibly);
        process.destroyForcibly();
        process.waitFor(KILL_WAIT_SECONDS, TimeUnit.SECONDS);
    }

    static boolean hasMainClass(Path target) throws IOException {
        return mainClass(target) != null;
    }

    private static String mainClass(Path target) throws IOException {
        try (JarFile jar = new JarFile(target.toFile())) {
            Manifest manifest = jar.getManifest();
            return manifest == null ? null : manifest.getMainAttributes().getValue(Attributes.Name.MAIN_CLASS);
        }
    }
}
