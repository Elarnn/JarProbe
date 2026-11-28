/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli;

import io.github.elarnn.jarprobe.core.Finding;
import io.github.elarnn.jarprobe.core.Lang;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.jar.Attributes;
import java.util.jar.JarFile;
import java.util.jar.Manifest;

/**
 * Runs the jar under inspection in a separate JVM under the agent and collects its findings.
 * This is not a sandbox: the agent only observes, the code runs with the user's privileges.
 * Child JVMs of the program get the agent too (JAVA_TOOL_OPTIONS), and their findings go into the same file;
 * the timeout applies to the whole process tree, and all descendants are killed at the end.
 *
 * Run folder: agent.jar, events.jsonl (agent findings), output.log (program output) and cwd -
 * the program's working folder, where the agent writes dumps of classes defined at runtime.
 */
final class DynamicRunner {

    private static final String DUMPS_DIR = "jarprobe-dumps";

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
        return run(target, timeout, timeShiftMillis, false);
    }

    /** @param hideVm stage 13: the agent substitutes neutral os.name, java.vm.name and java.vm.vendor for the program */
    Result run(Path target, Duration timeout, long timeShiftMillis, boolean hideVm)
            throws IOException, InterruptedException {
        if (mainClass(target) == null) {
            return Result.skipped(Lang.t("the manifest has no Main-Class - the jar does not start with java -jar "
                            + "(Fabric/Forge mods run only inside their loader)",
                    "в манифесте нет Main-Class — jar не запускается командой java -jar "
                            + "(моды Fabric/Forge запускаются только внутри своего загрузчика)"));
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
        if (hideVm) {
            agentArgs += ",hideVm=1";
        }
        agentArgs += AgentJar.langArg();
        long start = System.nanoTime();
        // The agent is attached via JAVA_TOOL_OPTIONS: both the program itself and every JVM
        // it launches (second stage) receive it. If the program clears the environment, the ProcessBuilder.start hook brings the agent back.
        ProcessBuilder builder = new ProcessBuilder(JavaExecutable.path(), "-jar", target.toAbsolutePath().toString())
                .directory(programDir.toFile())
                .redirectErrorStream(true)
                .redirectOutput(log.toFile());
        builder.environment().put("JAVA_TOOL_OPTIONS",
                AgentJar.toolOptions(agent, agentArgs, builder.environment().get("JAVA_TOOL_OPTIONS")));
        Process process = builder.start();
        // Empty stdin: a program waiting for input gets end of stream at once and does not hang until the timeout.
        process.getOutputStream().close();
        ProcessTree tree = new ProcessTree(process);
        boolean timedOut;
        Integer exitCode;
        try {
            timedOut = tree.await(timeout, () -> AgentEvents.pids(events));
            // Exit code only if the program itself finished before it (or its descendants) was killed.
            exitCode = process.isAlive() ? null : process.exitValue();
        } finally {
            // Timeout, scan cancellation (for example from the GUI) or normal completion: descendants must not be left alive.
            tree.killAll();
        }
        long durationMillis = Duration.ofNanos(System.nanoTime() - start).toMillis();

        ScanReport.Run run = new ScanReport.Run(true, null, exitCode, timedOut,
                durationMillis, workDir.toAbsolutePath().toString(), hideVm);
        return new Result(run, AgentEvents.read(events), programDir.resolve(DUMPS_DIR));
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
