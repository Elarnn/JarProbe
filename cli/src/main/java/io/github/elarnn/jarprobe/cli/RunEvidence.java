/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli;

import io.github.elarnn.jarprobe.core.Finding;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.jar.JarFile;

/** Recorded during the scan. Reading an exported report never opens paths supplied by the report. */
public record RunEvidence(boolean agentReady, int events, int targetEvents, int childProcesses,
                          boolean mainOnStack) {
    static RunEvidence collect(Path target, ScanReport.Run run, List<Finding> events, Set<String> serverClasses)
            throws IOException {
        Set<String> classes = serverClasses == null ? new HashSet<>() : serverClasses;
        String main = null;
        try (JarFile jar = new JarFile(target.toFile(), false)) {
            if (serverClasses == null) {
                jar.stream().map(e -> e.getName()).filter(n -> n.endsWith(".class"))
                        .map(ServerNoise::binaryName).forEach(classes::add);
            }
            try {
                var manifest = jar.getManifest();
                if (manifest != null) main = manifest.getMainAttributes().getValue("Main-Class");
            } catch (IOException ignored) {
                // A malformed manifest cannot establish a main frame.
            }
        }
        int hits = 0;
        boolean mainSeen = false;
        Set<String> pids = new HashSet<>();
        for (Finding event : events) {
            String pid = ReportSections.evidence(event, "pid=");
            if (pid != null && "child".equals(ReportSections.evidence(event, "role="))) {
                pids.add(pid);
            }
            boolean hit = event.className() != null && classes.contains(event.className());
            for (String line : event.evidence()) {
                if (line.startsWith("at ")) {
                    String owner = ServerNoise.frameClass(line);
                    hit |= classes.contains(owner);
                    mainSeen |= owner.equals(main) && line.contains(".main(");
                }
            }
            if (hit) {
                hits++;
            }
        }
        return new RunEvidence(ready(run.workDir()), events.size(), hits, pids.size(), mainSeen);
    }

    /**
     * The agent really replaced a value that gives away a virtual machine. In a server or a client (serverClasses is
     * not null) only the reads of the mod count: Minecraft and its libraries read these properties themselves.
     */
    static boolean vmHidden(List<Finding> events, Set<String> serverClasses) {
        return events.stream()
                .filter(event -> ReportSections.evidence(event, "returned=") != null)
                .anyMatch(event -> serverClasses == null || event.evidence().stream().anyMatch(line ->
                        line.startsWith("at ") && serverClasses.contains(ServerNoise.frameClass(line))));
    }

    private static boolean ready(String dir) {
        if (dir == null) {
            return false;
        }
        try (var in = Files.newInputStream(Path.of(dir, "output.log"))) {
            return new String(in.readNBytes(65536), StandardCharsets.ISO_8859_1)
                    .lines().anyMatch("[jarprobe] agent-ready"::equals);
        } catch (IOException ignored) {
            return false;
        }
    }
}
