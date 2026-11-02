package io.github.elarnn.jarprobe.gui;

import io.github.elarnn.jarprobe.cli.ScanReport;
import io.github.elarnn.jarprobe.core.Category;
import io.github.elarnn.jarprobe.core.Finding;
import io.github.elarnn.jarprobe.core.RiskLevel;
import io.github.elarnn.jarprobe.core.Source;
import org.junit.jupiter.api.Test;

import java.time.ZoneOffset;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FormatTest {

    private static Finding finding(String className, String method, String... evidence) {
        return new Finding(Source.DYNAMIC, Category.NETWORK, RiskLevel.HIGH, className, method, "d", List.of(evidence));
    }

    @Test
    void fileSizeUsesReadableUnits() {
        assertEquals("512 Б", Format.fileSize(512));
        assertTrue(Format.fileSize(2048).endsWith("КБ"), Format.fileSize(2048));
        assertTrue(Format.fileSize(5L * 1024 * 1024).endsWith("МБ"), Format.fileSize(5L * 1024 * 1024));
    }

    @Test
    void durationSwitchesToMinutes() {
        assertTrue(Format.duration(1500).endsWith("с"), Format.duration(1500));
        assertEquals("2 мин 5 с", Format.duration(125_000));
    }

    @Test
    void timeIsShownInGivenZoneWithMillis() {
        assertEquals("12:00:01.250", Format.time("2026-01-01T12:00:01.25Z", ZoneOffset.UTC));
        assertEquals("15:00:01.250", Format.time("2026-01-01T12:00:01.25Z", ZoneOffset.ofHours(3)));
        assertEquals("мусор", Format.time("мусор", ZoneOffset.UTC));
    }

    @Test
    void locationHasClassMethodAndLine() {
        assertEquals("a.Mod.send  ·  строка 10", Format.location(finding("a.Mod", "send", "line=10")));
        assertEquals("a.Mod", Format.location(finding("a.Mod", null)));
        assertNull(Format.location(finding(null, null)));
    }

    @Test
    void triggerLabelOnlyForForcedRuns() {
        assertNull(Format.triggerLabel(finding("a.Mod", "m")));
        assertEquals("вынужденный: сдвиг времени", Format.triggerLabel(finding("a.Mod", "m", "trigger=timeShift")));
        assertEquals("вынужденный: принудительный вызов", Format.triggerLabel(finding("a.Mod", "m", "trigger=forced")));
    }

    @Test
    void runSummaryCoversAllOutcomes() {
        assertEquals("Не запускался — причина", Format.runSummary(new ScanReport.Run(false, "причина", null, false, 0, null)));
        assertTrue(Format.runSummary(new ScanReport.Run(true, null, 0, false, 1200, "w")).startsWith("Завершился с кодом 0"));
        assertTrue(Format.runSummary(new ScanReport.Run(true, null, null, true, 2000, "w")).startsWith("Прерван по таймауту"));
    }
}
