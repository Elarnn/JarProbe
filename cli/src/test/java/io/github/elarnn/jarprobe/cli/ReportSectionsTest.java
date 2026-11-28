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
import io.github.elarnn.jarprobe.core.RiskLevel;
import io.github.elarnn.jarprobe.core.Source;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReportSectionsTest {

    private static Finding dynamic(String description, String... evidence) {
        return new Finding(Source.DYNAMIC, Category.NETWORK, RiskLevel.MEDIUM, "a.Mod", "send", description, List.of(evidence));
    }

    @Test
    void timelineIsSortedByTimeAndUntimedGoLast() {
        Finding late = dynamic("late", "time=2026-01-01T00:00:05Z");
        Finding untimed = dynamic("untimed", "host=localhost");
        Finding early = dynamic("early", "time=2026-01-01T00:00:01Z");
        ScanReport report = ReportBuilder.build(new ScanReport.Target("m.jar", 1, "x"), List.of(),
                new ScanReport.Run(true, null, 0, false, 1, null), List.of(late, untimed, early));

        List<String> order = ReportSections.timeline(report).stream().map(Finding::description).toList();

        assertEquals(List.of("early", "late", "untimed"), order);
    }

    @Test
    void evidenceAndStackFrames() {
        Finding finding = dynamic("x", "host=localhost", "at a.Mod.send(Mod.java:10)", "at a.Main.main(Main.java:3)");

        assertEquals("localhost", ReportSections.evidence(finding, "host="));
        assertNull(ReportSections.evidence(finding, "port="));
        assertEquals(List.of("a.Mod.send(Mod.java:10)", "a.Main.main(Main.java:3)"), ReportSections.stackFrames(finding));
    }

    private static ScanReport report(Finding... events) {
        return ReportBuilder.build(new ScanReport.Target("m.jar", 1, "x"), List.of(),
                new ScanReport.Run(true, null, 0, false, 1, null), List.of(events));
    }

    private static Finding inProcess(String description, String time, String pid, String role) {
        return dynamic(description, "time=" + time, "pid=" + pid, "ppid=1", "role=" + role);
    }

    @Test
    void singleProcessIsNotLabelled() {
        ScanReport report = report(inProcess("a", "2026-01-01T00:00:01Z", "10", "main"),
                inProcess("b", "2026-01-01T00:00:02Z", "10", "main"));

        assertEquals(java.util.Map.of(), ReportSections.processLabels(report));
        List<ReportSections.ProcessGroup> groups = ReportSections.timelineByProcess(report);
        assertEquals(1, groups.size());
        assertNull(groups.get(0).label());
        assertEquals(2, groups.get(0).events().size());
    }

    @Test
    void childProcessesAreNumberedByFirstEventAndGroupedAfterMain() {
        ScanReport report = report(
                inProcess("child-late", "2026-01-01T00:00:05Z", "30", "child"),
                inProcess("main-late", "2026-01-01T00:00:06Z", "10", "main"),
                inProcess("child-early", "2026-01-01T00:00:02Z", "20", "child"),
                inProcess("main-early", "2026-01-01T00:00:01Z", "10", "main"),
                dynamic("no-pid", "time=2026-01-01T00:00:07Z"));

        assertEquals(java.util.Map.of(
                "10", "основной процесс (pid 10)",
                "20", "дочерний процесс 1 (pid 20)",
                "30", "дочерний процесс 2 (pid 30)"), ReportSections.processLabels(report));

        List<ReportSections.ProcessGroup> groups = ReportSections.timelineByProcess(report);
        assertEquals(List.of("основной процесс (pid 10)", "дочерний процесс 1 (pid 20)",
                "дочерний процесс 2 (pid 30)", "неизвестный процесс"),
                groups.stream().map(ReportSections.ProcessGroup::label).toList());
        assertEquals(List.of("main-early", "main-late"),
                groups.get(0).events().stream().map(Finding::description).toList());
        assertEquals(List.of("child-early"), groups.get(1).events().stream().map(Finding::description).toList());
        assertEquals(List.of("no-pid"), groups.get(3).events().stream().map(Finding::description).toList());
    }

    @Test
    void htmlAndTextReportsLabelProcessesOnlyWhenThereAreSeveral() {
        ScanReport several = report(inProcess("main-event", "2026-01-01T00:00:01Z", "10", "main"),
                inProcess("child-event", "2026-01-01T00:00:02Z", "20", "child"));
        ScanReport one = report(inProcess("main-event", "2026-01-01T00:00:01Z", "10", "main"));

        String html = HtmlReport.render(several);
        assertTrue(html.contains("<h3 class=\"proc\">основной процесс (pid 10)</h3>"), html);
        assertTrue(html.contains("<h3 class=\"proc\">дочерний процесс 1 (pid 20)</h3>"), html);
        assertTrue(TextReport.render(several).contains("[дочерний процесс 1 (pid 20)]"));

        assertFalse(HtmlReport.render(one).contains("<h3 class=\"proc\">"));
        assertFalse(TextReport.render(one).contains("процесс 1"));
        assertFalse(TextReport.render(one).contains("[основной процесс"));
    }

    @Test
    void shortTimeCutsDateAndZone() {
        assertEquals("12:00:01.5", ReportSections.shortTime("2026-01-01T12:00:01.5Z"));
        assertEquals("не время", ReportSections.shortTime("не время"));
    }
}
