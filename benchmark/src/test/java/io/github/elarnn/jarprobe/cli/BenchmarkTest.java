/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.elarnn.jarprobe.core.Finding;
import io.github.elarnn.jarprobe.core.RiskLevel;
import io.github.elarnn.jarprobe.core.Source;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Offline replay. All inputs are JSON. Paths inside reports are never opened. */
class BenchmarkTest {
    private static final ObjectMapper JSON = new ObjectMapper()
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);

    record Case(String id, Verdict expected, List<Assessment.Kind> threats, List<Finding> findings) {}
    record Row(String id, Verdict expected, Verdict actual, Verdict previous, List<Assessment.Kind> threats,
               Assessment.Coverage coverage, int grouped, long micros, Boolean passed) {}
    record Summary(int cases, int passed, int unexpectedHigh, int missedHigh, int changed, List<Row> rows) {}

    private final Map<String, Verdict> baseline = new HashMap<>();
    private final List<Row> rows = new ArrayList<>();

    @Test
    void compare() throws Exception {
        String previous = System.getProperty("benchmark.baseline");
        if (!previous.isBlank()) {
            for (Row row : JSON.readValue(Path.of(previous).toFile(), Summary.class).rows()) {
                baseline.put(row.id(), row.actual());
            }
        }
        try (var stream = getClass().getResourceAsStream("/cases.json")) {
            for (Case test : JSON.readValue(stream, Case[].class)) {
                var data = test.findings();
                int events = (int) data.stream().filter(f -> f.source() == Source.DYNAMIC).count();
                var run = events == 0 ? new ScanReport.Run(false, "static", null, false, 0, null)
                        : new ScanReport.Run(true, null, 0, false, 1, null)
                                .observed(new RunEvidence(true, events, events, 0, false));
                replay(test, run, null, null);
            }
        }
        String reports = System.getProperty("benchmark.reports");
        if (!reports.isBlank()) {
            try (var files = Files.list(Path.of(reports))) {
                for (Path path : files.filter(f -> f.toString().endsWith(".json")).sorted().toList()) {
                    saved(path);
                }
            }
        }
        finish(Path.of(System.getProperty("benchmark.output")));
    }

    private void saved(Path file) throws Exception {
        if (Files.size(file) > 64L * 1024 * 1024) throw new IllegalArgumentException("Report too large: " + file);
        var original = JSON.readValue(file.toFile(), ScanReport.class);
        var all = new ArrayList<>(ReportSections.staticFindings(original));
        all.addAll(ReportSections.timeline(original));
        String id = "replay/" + file.getFileName() + "/" + original.target().sha256();
        replay(new Case(id, null, null, all), original.run(), original.unverified(), original.verdict());
    }

    private void replay(Case test, ScanReport.Run run, ScanReport.UnverifiedMod unverified, Verdict old) {
        long start = System.nanoTime();
        List<Finding> statics = new ArrayList<>();
        List<Finding> dynamics = new ArrayList<>();
        for (Finding f : test.findings()) {
            if (ReportSections.evidence(f, "derived=") != null) continue;
            String moved = ReportSections.evidence(f, "risk=");
            if (moved != null && moved.contains(" → ")) {
                RiskLevel original = RiskLevel.valueOf(moved.substring(0, moved.indexOf(" → ")));
                f = new Finding(f.source(), f.category(), original, f.className(), f.methodName(), f.description(),
                        f.evidence().stream().filter(e -> !e.startsWith("risk=")).toList());
            }
            (f.source() == Source.STATIC ? statics : dynamics).add(f);
        }
        dynamics.addAll(BehaviorRules.derive(dynamics));
        var report = ReportBuilder.build(new ScanReport.Target("fixture.jar", 0, ""), statics, run, dynamics, unverified);
        List<Assessment.Kind> kinds = report.assessment().threats().stream().map(Assessment.Threat::kind).toList();
        Boolean ok = test.expected() == null ? null : report.verdict() == test.expected() && kinds.equals(test.threats());
        rows.add(new Row(test.id(), test.expected(), report.verdict(), baseline.getOrDefault(test.id(), old),
                kinds, report.assessment().coverage(), report.assessment().obfuscation().size(),
                (System.nanoTime() - start) / 1000, ok));
        System.out.println(test.id() + " " + report.verdict() + " " + kinds + " " + report.assessment().coverage());
    }

    private void finish(Path file) throws Exception {
        int passed = 0, falseAlarms = 0, missed = 0, changed = 0, labelled = 0;
        for (Row row : rows) {
            if (row.previous() != null && row.actual() != row.previous()) changed++;
            if (row.expected() == null) continue;
            labelled++;
            if (row.passed()) passed++;
            boolean actual = row.actual().compareTo(Verdict.SUSPICIOUS) >= 0;
            boolean expected = row.expected().compareTo(Verdict.SUSPICIOUS) >= 0;
            if (actual && !expected) falseAlarms++;
            if (!actual && expected) missed++;
        }
        Files.createDirectories(file.getParent());
        JSON.writerWithDefaultPrettyPrinter().writeValue(file.toFile(),
                new Summary(labelled, passed, falseAlarms, missed, changed, rows));
        System.out.println("Benchmark: " + passed + "/" + labelled + ", changed: " + changed + " -> " + file);
        assertEquals(labelled, passed, "See " + file);
    }
}
