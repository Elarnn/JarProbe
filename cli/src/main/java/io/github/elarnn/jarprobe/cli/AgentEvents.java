package io.github.elarnn.jarprobe.cli;

import io.github.elarnn.jarprobe.core.Finding;
import io.github.elarnn.jarprobe.core.FindingJson;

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
                    throw new IOException(events + ":" + (i + 1) + ": некорректная находка агента", e);
                }
            }
        }
        return findings;
    }
}
