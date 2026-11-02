package io.github.elarnn.jarprobe.cli;

import io.github.elarnn.jarprobe.core.Category;
import io.github.elarnn.jarprobe.core.Finding;
import io.github.elarnn.jarprobe.core.RiskLevel;
import io.github.elarnn.jarprobe.core.Source;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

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

    @Test
    void shortTimeCutsDateAndZone() {
        assertEquals("12:00:01.5", ReportSections.shortTime("2026-01-01T12:00:01.5Z"));
        assertEquals("не время", ReportSections.shortTime("не время"));
    }
}
