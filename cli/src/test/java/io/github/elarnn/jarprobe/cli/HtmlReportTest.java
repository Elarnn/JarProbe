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
import io.github.elarnn.jarprobe.core.RiskLevel;
import io.github.elarnn.jarprobe.core.Source;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HtmlReportTest {

    private static final ScanReport.Target TARGET = new ScanReport.Target("mod.jar", 2048, "abc123");
    private static final ScanReport.Run RUN = new ScanReport.Run(true, null, 0, false, 400, "work/dir");

    private ScanReport sampleReport() {
        Finding staticNet = new Finding(Source.STATIC, Category.NETWORK, RiskLevel.MEDIUM, "a.Mod", "send",
                "Вызов new Socket()", List.of("api=java.net.Socket.<init>", "line=10", "location=mod.jar!/a/Mod.class"));
        Finding dynamicNet = new Finding(Source.DYNAMIC, Category.NETWORK, RiskLevel.MEDIUM, "a.Mod", "send",
                "Сетевое подключение к localhost:8080",
                List.of("host=localhost", "trigger=forced", "time=2026-01-01T00:00:01Z", "at a.Mod.send(Mod.java:10)"));
        Finding dynamicProcess = new Finding(Source.DYNAMIC, Category.PROCESS, RiskLevel.HIGH, "a.Other", "run",
                "Запуск процесса", List.of("time=2026-01-01T00:00:00Z", "at a.Other.run(Other.java:5)"));
        // Dangerous characters in the description - checking escaping.
        Finding nasty = new Finding(Source.STATIC, Category.OBFUSCATION, RiskLevel.LOW, "x.Evil", "boom",
                "<script>alert(\"&\")</script>", List.of("line=3"));
        Finding metadata = new Finding(Source.STATIC, Category.METADATA, RiskLevel.INFO, null, null,
                "Мод Fabric: Sample", List.of("loader=fabric", "id=sample"));

        return ReportBuilder.build(TARGET, List.of(staticNet, nasty, metadata), RUN, List.of(dynamicNet, dynamicProcess));
    }

    @Test
    void rendersVerdictReasonsAndSections() {
        String html = HtmlReport.render(sampleReport());

        assertTrue(html.startsWith("<!DOCTYPE html>"), "нет DOCTYPE");
        assertTrue(html.contains("Таймлайн динамических событий"), "нет таймлайна");
        assertTrue(html.contains("Статические находки"), "нет статических находок");
        assertTrue(html.contains("Статика нашла, динамика подтвердила"), "нет связей");
        assertTrue(html.contains("Сведения о моде"), "нет метаданных");
        assertTrue(html.contains("<code>a.Mod.send</code>"), "нет связанного метода");
    }

    @Test
    void rendersInEnglishWhenTheLanguageIsEnglish() {
        Lang before = Lang.current();
        Lang.set(Lang.EN);
        try {
            ScanReport report = sampleReport();
            String html = HtmlReport.render(report);
            String text = TextReport.render(report);

            assertTrue(html.contains("<html lang=\"en\">"), "the page language is not English");
            assertTrue(html.contains("Timeline of the run events"), html);
            assertTrue(html.contains("Found by static analysis, confirmed by the run"), html);
            assertTrue(text.contains("VERDICT: "), text);
            assertTrue(text.contains("Run: exited with code 0 after 0.4 s"), text);
            assertFalse(text.contains("Сведения о моде"), text);
        } finally {
            Lang.set(before);
        }
    }

    @Test
    void unverifiedBlockAppearsOnlyForUnverifiedMods() {
        assertFalse(HtmlReport.render(sampleReport()).contains(ScanReport.UnverifiedMod.modTitle()));

        ScanReport report = ReportBuilder.build(TARGET, List.of(), RUN, List.of(), ScanReport.UnverifiedMod.of("Fabric"));
        String html = HtmlReport.render(report);

        assertTrue(html.contains("class=\"notice\""), "нет блока предупреждения");
        assertTrue(html.contains(ScanReport.UnverifiedMod.modTitle()));
        assertTrue(html.contains("Fabric"));
    }

    @Test
    void textReportShowsUnverifiedBlock() {
        ScanReport report = ReportBuilder.build(TARGET, List.of(), RUN, List.of(), ScanReport.UnverifiedMod.of("Forge"));

        assertTrue(TextReport.render(report).contains("ВНИМАНИЕ: " + ScanReport.UnverifiedMod.modTitle()));
        assertFalse(TextReport.render(sampleReport()).contains("ВНИМАНИЕ"));
    }

    @Test
    void isSelfContainedWithoutExternalResources() {
        String html = HtmlReport.render(sampleReport());

        assertTrue(html.contains("<style>"), "стили должны быть встроены");
        assertFalse(html.contains("<script"), "в самодостаточном отчёте не должно быть script");
        assertFalse(html.contains("src="), "не должно быть внешних src");
        assertFalse(html.contains("href="), "не должно быть внешних href");
    }

    @Test
    void escapesDangerousText() {
        String html = HtmlReport.render(sampleReport());

        assertFalse(html.contains("<script>alert"), "описание с разметкой не экранировано");
        assertTrue(html.contains("&lt;script&gt;alert(&quot;&amp;&quot;)&lt;/script&gt;"), "нет экранированного описания");
    }

    @Test
    void collapsibleStacksUseNativeDetails() {
        String html = HtmlReport.render(sampleReport());

        assertTrue(html.contains("<details"), "стек должен раскрываться через details");
        assertTrue(html.contains("a.Other.run(Other.java:5)"), "нет кадра стека");
    }

    @Test
    void timelineOrdersEventsByTime() {
        String html = HtmlReport.render(sampleReport());

        // Take only the timeline section: "Сетевое подключение" also occurs in the links section above.
        int from = html.indexOf("Таймлайн динамических событий");
        int to = html.indexOf("Статические находки");
        String timeline = html.substring(from, to);

        // The process at 00:00:00 must come before the network connection at 00:00:01.
        int process = timeline.indexOf("Запуск процесса");
        int network = timeline.indexOf("Сетевое подключение");
        assertTrue(process > 0 && network > process,
                "таймлайн не упорядочен по времени: process=" + process + " network=" + network);
    }

    @Test
    void escapeHandlesNull() {
        assertEquals("", HtmlReport.escape(null));
    }
}
