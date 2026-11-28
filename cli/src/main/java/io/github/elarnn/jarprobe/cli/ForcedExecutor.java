/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli;

import io.github.elarnn.jarprobe.core.Category;
import io.github.elarnn.jarprobe.core.Finding;
import io.github.elarnn.jarprobe.core.Lang;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Targeted execution of suspicious code (stage 8): runs ForcedExecutionLauncher in a separate
 * JVM under the agent, passes it the list of suspicious methods from static analysis and, if needed, enables
 * the time shift. All findings of this pass are marked as forced execution (the agent is given a trigger).
 *
 * This is not a sandbox: like an ordinary run, the code runs with the user's privileges - the agent only observes.
 */
final class ForcedExecutor {

    /** Class and method for a forced call; the specifier for the launcher is className#methodName. */
    record MethodRef(String className, String methodName) {

        String spec() {
            return className + "#" + methodName;
        }
    }

    /**
     * @param timeShiftMillis time shift for the pass (0 - no shift)
     * @param workRoot        where to create the working folder; null - the system temp folder
     */
    record Options(Duration timeout, long timeShiftMillis, Path workRoot) {
    }

    private ForcedExecutor() {
    }

    /** Suspicious methods from static findings: those with a known class and method, except metadata. */
    static List<MethodRef> suspiciousMethods(List<Finding> staticFindings) {
        Set<MethodRef> refs = new LinkedHashSet<>();
        for (Finding finding : staticFindings) {
            if (finding.category() != Category.METADATA && finding.className() != null && finding.methodName() != null) {
                refs.add(new MethodRef(finding.className(), finding.methodName()));
            }
        }
        return new ArrayList<>(refs);
    }

    static List<Finding> run(Path target, List<MethodRef> methods, Options options)
            throws IOException, InterruptedException {
        if (methods.isEmpty() && options.timeShiftMillis() == 0) {
            return List.of();
        }
        Path workDir = options.workRoot() == null
                ? Files.createTempDirectory("jarprobe-forced-")
                : Files.createTempDirectory(options.workRoot(), "jarprobe-forced-");
        Path agent = AgentJar.extractTo(workDir);
        Path events = workDir.resolve("events.jsonl");
        Path specsFile = writeSpecs(workDir, methods);
        Path log = workDir.resolve("output.log");

        StringBuilder agentArgs = new StringBuilder("output=").append(events.toAbsolutePath()).append(",trigger=forced");
        if (options.timeShiftMillis() != 0) {
            agentArgs.append(",timeShift=").append(options.timeShiftMillis());
        }
        agentArgs.append(AgentJar.langArg());

        // The agent is passed to child JVMs launched by the code under inspection too (as in DynamicRunner).
        ProcessBuilder builder = new ProcessBuilder(JavaExecutable.path(),
                "-cp", launcherClasspath(),
                "io.github.elarnn.jarprobe.cli.ForcedExecutionLauncher",
                target.toAbsolutePath().toString(),
                specsFile.toAbsolutePath().toString())
                .directory(Files.createDirectories(workDir.resolve("cwd")).toFile())
                .redirectErrorStream(true)
                .redirectOutput(log.toFile());
        builder.environment().put("JAVA_TOOL_OPTIONS",
                AgentJar.toolOptions(agent, agentArgs.toString(), builder.environment().get("JAVA_TOOL_OPTIONS")));
        Process process = builder.start();
        process.getOutputStream().close();
        ProcessTree tree = new ProcessTree(process);
        try {
            tree.await(options.timeout(), () -> AgentEvents.pids(events));
        } finally {
            tree.killAll();
        }
        return AgentEvents.read(events);
    }

    private static Path writeSpecs(Path workDir, List<MethodRef> methods) throws IOException {
        List<String> lines = methods.stream().map(MethodRef::spec).toList();
        Path specsFile = workDir.resolve("specs.txt");
        Files.write(specsFile, lines, StandardCharsets.UTF_8);
        return specsFile;
    }

    /** Class folder or jar containing the launcher itself - it goes onto the child JVM's classpath. */
    private static String launcherClasspath() throws IOException {
        try {
            return Path.of(ForcedExecutionLauncher.class.getProtectionDomain().getCodeSource().getLocation().toURI())
                    .toString();
        } catch (URISyntaxException | NullPointerException e) {
            throw new IOException(Lang.t("Could not find where ForcedExecutionLauncher lies",
                    "Не удалось определить расположение ForcedExecutionLauncher"), e);
        }
    }
}
