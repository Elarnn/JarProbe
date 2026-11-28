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
import io.github.elarnn.jarprobe.core.Libraries.Library;
import io.github.elarnn.jarprobe.core.RiskLevel;
import io.github.elarnn.jarprobe.core.Source;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Grouping the noise in the report: library packages, repeated events and the risk of a capability
 * depending on where it is and where it leads. The package list comes from the configuration.
 */
class ReportNoiseTest {

    private static final ScanReport.Target TARGET = new ScanReport.Target("mod.jar", 1, "00");
    private static final ScanReport.Run RUN = new ScanReport.Run(true, null, 0, false, 10, "work");

    /** A made-up library: the report must not depend on which real packages are in the default list. */
    private static final List<Library> FAKE = List.of(new Library("fake.lib.", "Фейковая библиотека"));

    @Test
    void quietLibraryFindingsCollapseIntoAGroupWithACounter() {
        List<Finding> statics = new ArrayList<>();
        for (int i = 0; i < 7; i++) {
            statics.add(api(RiskLevel.LOW, Category.FILE, "fake.lib.Loader", "read" + i,
                    "Вызов Files.readAllBytes() — чтение файла", "java.nio.file.Files.readAllBytes"));
        }
        statics.add(api(RiskLevel.MEDIUM, Category.NETWORK, "a.Mod", "send",
                "Вызов URL.openStream() — загрузка данных по URL", "java.net.URL.openStream"));

        ScanReport report = build(statics, List.of());

        assertEquals(1, report.libraries().size(), report.libraries().toString());
        ScanReport.LibraryGroup group = report.libraries().get(0);
        assertEquals("Фейковая библиотека", group.library());
        assertEquals(7, group.count());
        assertEquals(RiskLevel.LOW, group.maxRisk());
        assertEquals(1, group.examples().size(), group.examples().toString());
        // Only the own code of the jar is left in the list.
        assertEquals(List.of("a.Mod"), report.staticOnly().stream().map(Finding::className).toList());
    }

    @Test
    void aJarThatIsTheLibraryItselfIsNotCollapsedAndGetsNoDiscount() {
        Finding bloat = new Finding(Source.STATIC, Category.OBFUSCATION, RiskLevel.INFO, null, null,
                "Jar целиком состоит из пакета", List.of("bloat=библиотечные классы", "libraryClasses=465",
                "totalClasses=465", "library=Фейковая библиотека: 465", "self=Фейковая библиотека"));
        Finding quiet = api(RiskLevel.LOW, Category.FILE, "fake.lib.Loader", "read",
                "Вызов Files.readAllBytes() — чтение файла", "java.nio.file.Files.readAllBytes");
        Finding exec = api(RiskLevel.HIGH, Category.PROCESS, "fake.lib.Updater", "update",
                "Вызов Runtime.exec() — запуск процесса", "java.lang.Runtime.exec");

        ScanReport report = build(List.of(bloat, quiet, exec), List.of());

        assertTrue(report.libraries().isEmpty(), report.libraries().toString());
        assertEquals(2, report.staticOnly().size(), report.staticOnly().toString());
        assertTrue(report.staticOnly().stream().anyMatch(f -> f.risk() == RiskLevel.HIGH));
        assertEquals("Фейковая библиотека", report.bloat().self());
        assertTrue(report.bloat().heading().contains("Фейковая библиотека"));
    }

    @Test
    void aLoudFindingInALibraryPackageStaysVisibleAndTheVerdictDoesNotChange() {
        Finding hidden = new Finding(Source.STATIC, Category.OBFUSCATION, RiskLevel.HIGH,
                "fake.lib.Payload", "init", "Класс спрятан в библиотечном пакете", List.of());
        Finding quiet = api(RiskLevel.LOW, Category.FILE, "fake.lib.Loader", "read",
                "Вызов Files.readAllBytes() — чтение файла", "java.nio.file.Files.readAllBytes");

        ScanReport report = build(List.of(hidden, quiet), List.of());

        assertEquals(List.of("fake.lib.Payload"), report.staticOnly().stream().map(Finding::className).toList());
        assertEquals(1, report.libraries().get(0).count());
        assertEquals(Verdict.SUSPICIOUS, report.verdict());
    }

    @Test
    void execInALibraryIsOneStepQuieterThanExecInUnknownCode() {
        Finding library = api(RiskLevel.HIGH, Category.PROCESS, "fake.lib.Updater", "update",
                "Вызов Runtime.exec() — запуск процесса", "java.lang.Runtime.exec");
        Finding own = api(RiskLevel.HIGH, Category.PROCESS, "a.Mod", "run",
                "Вызов Runtime.exec() — запуск процесса", "java.lang.Runtime.exec");

        ScanReport report = build(List.of(library, own), List.of());

        assertEquals(List.of(RiskLevel.HIGH, RiskLevel.MEDIUM),
                report.staticOnly().stream().map(Finding::risk).toList());
        Finding lowered = report.staticOnly().get(1);
        assertEquals("fake.lib.Updater", lowered.className());
        assertTrue(ReportSections.evidence(lowered, "risk=").contains("Фейковая библиотека"),
                lowered.evidence().toString());
    }

    @Test
    void networkRiskDependsOnWhereTheRunConnected() {
        ScanReport report = build(List.of(), List.of(
                connect("localhost"), connect("maven.fabricmc.net"), connect("203.0.113.7"), connect("example.org")));

        assertEquals(List.of(RiskLevel.HIGH, RiskLevel.MEDIUM, RiskLevel.LOW, RiskLevel.LOW),
                report.dynamicOnly().stream().map(Finding::risk).toList());
        assertEquals("203.0.113.7", ReportSections.evidence(report.dynamicOnly().get(0), "host="));
        assertEquals("example.org", ReportSections.evidence(report.dynamicOnly().get(1), "host="));
    }

    @Test
    void aDerivedFindingKeepsItsOwnRisk() {
        Finding derived = new Finding(Source.DYNAMIC, Category.NETWORK, RiskLevel.HIGH, "a.Mod", "send",
                "Соединение с адресом следующей стадии", List.of("host=127.0.0.1", "derived=DEAD_DROP_CONNECT"));

        ScanReport report = build(List.of(), List.of(derived));

        assertEquals(RiskLevel.HIGH, report.dynamicOnly().get(0).risk());
        assertNull(ReportSections.evidence(report.dynamicOnly().get(0), "risk="));
    }

    @Test
    void identicalEventsBecomeOneLineWithACounter() {
        List<Finding> events = new ArrayList<>();
        for (int i = 0; i < 1207; i++) {
            events.add(new Finding(Source.DYNAMIC, Category.REFLECTION, RiskLevel.LOW, "a.Mod", "init",
                    "Загрузка класса по имени: a.Hidden",
                    List.of("event=REFLECTION", "time=2026-01-01T00:00:0" + (i % 10) + "Z", "pid=10")));
        }
        events.add(new Finding(Source.DYNAMIC, Category.FILE, RiskLevel.LOW, "a.Mod", "save",
                "Запись в файл", List.of("event=FILE_WRITE", "time=2026-01-01T00:00:09Z", "pid=10")));

        ScanReport report = build(List.of(), events);
        List<ReportSections.Repeated> collapsed = ReportSections.collapse(ReportSections.timeline(report));

        assertEquals(2, collapsed.size(), collapsed.toString());
        assertEquals(1207, collapsed.get(0).count());
        assertEquals(1, collapsed.get(1).count());
        // Both the text and the HTML report show the counter instead of a thousand identical lines.
        assertTrue(TextReport.render(report).contains("(x1207)"));
        assertTrue(HtmlReport.render(report).contains("&times;1207"));
    }

    @Test
    void defineClassGoesBeforeOtherFindingsOfTheSameRisk() {
        Finding ordinary = api(RiskLevel.MEDIUM, Category.NETWORK, "a.Mod", "send",
                "Вызов URL.openStream() — загрузка данных по URL", "java.net.URL.openStream");
        Finding defineClass = api(RiskLevel.MEDIUM, Category.CLASS_LOADING, "a.Mod", "load",
                "Вызов ClassLoader.defineClass() — определение класса из байтов",
                "java.lang.ClassLoader.defineClass");

        ScanReport report = build(List.of(ordinary, defineClass), List.of());

        assertEquals(List.of("load", "send"), report.staticOnly().stream().map(Finding::methodName).toList());
    }

    @Test
    void libraryPaddingBecomesANoticeAndNotAFinding() {
        Finding bloat = new Finding(Source.STATIC, Category.OBFUSCATION, RiskLevel.INFO, null, null,
                "Из 1000 классов jar 900 принадлежат известным библиотекам",
                List.of("bloat=библиотечные классы", "libraryClasses=900", "totalClasses=1000",
                        "library=Фейковая библиотека: 900"));

        ScanReport report = build(List.of(bloat), List.of());

        assertNotNull(report.bloat());
        assertEquals(900, report.bloat().libraryClasses());
        assertEquals(1000, report.bloat().totalClasses());
        assertEquals(List.of("Фейковая библиотека: 900"), report.bloat().libraries());
        assertTrue(report.staticOnly().isEmpty(), report.staticOnly().toString());
        assertEquals(0L, report.totals().get(RiskLevel.INFO));
        assertTrue(TextReport.render(report).contains(ScanReport.Bloat.title()));
        assertTrue(HtmlReport.render(report).contains(HtmlReport.escape(ScanReport.Bloat.title())));
        assertEquals(Verdict.CLEAN, report.verdict());
    }

    @Test
    void aReportWithoutNoiseHasNoGroupsAndNoNotice() {
        ScanReport report = build(List.of(api(RiskLevel.MEDIUM, Category.NETWORK, "a.Mod", "send",
                "Вызов URL.openStream() — загрузка данных по URL", "java.net.URL.openStream")), List.of());

        assertTrue(report.libraries().isEmpty());
        assertNull(report.bloat());
        assertFalse(TextReport.render(report).contains("Свёрнуто"));
    }

    private static ScanReport build(List<Finding> statics, List<Finding> dynamics) {
        return ReportBuilder.build(TARGET, statics, RUN, dynamics, null, FAKE);
    }

    private static Finding api(RiskLevel risk, Category category, String className, String method,
                               String description, String api) {
        return new Finding(Source.STATIC, category, risk, className, method, description,
                List.of("api=" + api, "location=mod.jar!/" + className.replace('.', '/') + ".class"));
    }

    private static Finding connect(String host) {
        return new Finding(Source.DYNAMIC, Category.NETWORK, RiskLevel.MEDIUM, null, null,
                "Сетевое подключение к " + host + ":443",
                List.of("event=NETWORK_CONNECT", "host=" + host, "port=443"));
    }
}
