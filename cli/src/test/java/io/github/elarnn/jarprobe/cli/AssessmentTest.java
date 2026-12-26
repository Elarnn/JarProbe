/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.elarnn.jarprobe.core.*;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

class AssessmentTest {
    private static final ScanReport.Target TARGET = new ScanReport.Target("sample.jar", 1, "abc");

    private static ScanReport.Run run(boolean ready, int events, int hits) {
        return new ScanReport.Run(true, null, 0, false, 75, null)
                .observed(new RunEvidence(ready, events, hits, 0, false));
    }

    @Test
    void shortRunIsNotAProxyForCoverage() {
        assertEquals(Assessment.Coverage.STATIC_ONLY, Assessment.coverage(
                new ScanReport.Run(false, "static", null, false, 0, null), null));
        assertEquals(Assessment.Coverage.NO_AGENT, Assessment.coverage(run(false, 0, 0), null));
        assertEquals(Assessment.Coverage.PARTIAL, Assessment.coverage(run(true, 200, 0), null));
        assertEquals(Assessment.Coverage.OBSERVED, Assessment.coverage(run(true, 1, 1), null));
        assertEquals(Assessment.Coverage.PARTIAL, Assessment.coverage(run(true, 1, 1),
                ScanReport.UnverifiedMod.of("Fabric")));
        assertEquals(Assessment.Coverage.PARTIAL, Assessment.coverage(
                new ScanReport.Run(true, null, null, true, 50, null), null));
        assertEquals(Assessment.Coverage.FAILED, Assessment.coverage(
                new ScanReport.Run(true, null, 1, false, 50, null), null));
        assertEquals(Verdict.REVIEW, ReportBuilder.build(TARGET, List.of(), run(false, 0, 0), List.of()).verdict());
    }

    @Test
    void groupingPreservesCountsAndAllRawRows() throws Exception {
        List<Finding> rows = IntStream.range(0, 185).mapToObj(i -> new Finding(Source.STATIC,
                Category.OBFUSCATION, RiskLevel.HIGH, "mod.<test>" + i, null, "indy-" + i,
                List.of("indyCustom=12"))).toList();
        var report = ReportBuilder.build(TARGET, rows, run(true, 0, 0), List.of());
        var group = report.assessment().obfuscation().getFirst();
        assertEquals(185, group.count());
        assertEquals(185, group.classes());
        assertEquals(3, group.examples().size());
        assertEquals(Verdict.SUSPICIOUS, report.verdict());
        assertEquals(185L, report.totals().get(RiskLevel.HIGH));
        assertEquals(185, report.staticOnly().size());
        assertTrue(report.assessment().visible(rows).isEmpty());
        assertFalse(TextReport.render(report).contains("indy-184"));
        String html = HtmlReport.render(report);
        assertFalse(html.contains("indy-184"));
        assertTrue(html.contains("&lt;test&gt;"));
        ObjectMapper mapper = new ObjectMapper();
        var json = mapper.readTree(mapper.writeValueAsBytes(report));
        assertEquals(185, json.at("/assessment/obfuscation/0/count").asInt());
        assertEquals(185, json.get("staticOnly").size());
    }

    @Test
    void unrelatedObfuscationAndCriticalEvidenceStayVisible() {
        var rows = IntStream.range(0, 5).mapToObj(i -> new Finding(Source.STATIC, Category.OBFUSCATION,
                i == 4 ? RiskLevel.CRITICAL : RiskLevel.HIGH, "a.C" + i, null, "x",
                List.of(i == 3 ? "coverage=ENTRY_TOO_LARGE" : "totalNames=7"))).toList();
        var report = ReportBuilder.build(TARGET, rows, run(true, 0, 0), List.of());
        assertEquals(2, report.assessment().visible(rows).size());
        assertEquals(Verdict.DANGEROUS, report.verdict());
    }

    @Test
    void distinctThreatsHaveSourcesAndLocationsWithoutLeakingPathsInSummaries() {
        Finding drop = new Finding(Source.STATIC, Category.PROCESS, RiskLevel.CRITICAL, "m.C", "init",
                "test", List.of("chain=WRITE_SCRIPT_EXEC"));
        Finding read = new Finding(Source.DYNAMIC, Category.FILE, RiskLevel.LOW, "m.D", "load", "read",
                List.of("event=FILE_READ", "path=/private/launcher_accounts.json"));
        var report = ReportBuilder.build(TARGET, List.of(drop), run(true, 2, 2), List.of(read, read));
        assertEquals(List.of(Assessment.Kind.DROPPER, Assessment.Kind.SENSITIVE_ACCESS),
                report.assessment().threats().stream().map(Assessment.Threat::kind).toList());
        assertEquals("m.D.load", report.assessment().threats().getLast().location());
        assertFalse(report.assessment().threats().toString().contains("/private"));
        assertTrue(HtmlReport.render(report).contains("m.D.load"));
    }
}
