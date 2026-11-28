/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli;

import io.github.elarnn.jarprobe.core.Finding;
import io.github.elarnn.jarprobe.core.FindingJson;
import io.github.elarnn.jarprobe.core.Lang;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Reads agent findings from the events.jsonl file (JSON Lines). */
final class AgentEvents {

    private AgentEvents() {
    }

    /** pids of all processes that sent events (evidence pid=); on a read error - empty, waiting continues. */
    static List<Long> pids(Path events) {
        try {
            return read(events).stream()
                    .map(finding -> ReportSections.evidence(finding, "pid="))
                    .filter(pid -> pid != null && pid.matches("\\d+"))
                    .map(Long::valueOf)
                    .distinct()
                    .toList();
        } catch (IOException e) {
            return List.of();
        }
    }

    /**
     * Findings by line. If the process is killed mid-write, the last line may be cut off -
     * it is skipped; an error in any other line means the file is corrupted.
     */
    static List<Finding> read(Path events) throws IOException {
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
                    throw new IOException(events + ":" + (i + 1) + Lang.t(": invalid agent finding", ": некорректная находка агента"), e);
                }
            }
        }
        return findings;
    }
}
