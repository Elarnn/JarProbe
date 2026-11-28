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

import java.nio.charset.Charset;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Correlation and verdict on synthetic findings. */
class ReportBuilderTest {

    private static final ScanReport.Target TARGET = new ScanReport.Target("mod.jar", 1, "00");
    private static final ScanReport.Run RUN = new ScanReport.Run(true, null, 0, false, 10, "work");

    @Test
    void confirmationRaisesRiskOneLevel() {
        ScanReport report = build(
                List.of(finding(Source.STATIC, Category.NETWORK, RiskLevel.MEDIUM, "a.Mod", "send")),
                List.of(finding(Source.DYNAMIC, Category.NETWORK, RiskLevel.MEDIUM, "a.Mod", "send")));

        assertEquals(1, report.confirmed().size());
        assertEquals(RiskLevel.HIGH, report.confirmed().get(0).risk());
        assertTrue(report.staticOnly().isEmpty());
        assertTrue(report.dynamicOnly().isEmpty());
        assertEquals(Verdict.SUSPICIOUS, report.verdict());
    }

    @Test
    void hiddenClassConfirmedByClassLoading() {
        ScanReport report = build(
                List.of(finding(Source.STATIC, Category.OBFUSCATION, RiskLevel.HIGH, "a.Mod", "init")),
                List.of(finding(Source.DYNAMIC, Category.CLASS_LOADING, RiskLevel.HIGH, "a.Mod", "init")));

        assertEquals(RiskLevel.CRITICAL, report.confirmed().get(0).risk());
        assertEquals(Verdict.DANGEROUS, report.verdict());
    }

    @Test
    void sameMethodDifferentBehaviourIsLinkedButNotRaised() {
        ScanReport report = build(
                List.of(finding(Source.STATIC, Category.NETWORK, RiskLevel.LOW, "a.Mod", "init")),
                List.of(finding(Source.DYNAMIC, Category.FILE, RiskLevel.LOW, "a.Mod", "init")));

        assertEquals(1, report.confirmed().size());
        assertEquals(RiskLevel.LOW, report.confirmed().get(0).risk());
        assertEquals(Verdict.CLEAN, report.verdict());
    }

    @Test
    void unmatchedFindingsAndMetadataAreSeparated() {
        Finding staticFile = finding(Source.STATIC, Category.FILE, RiskLevel.LOW, "a.Mod", "save");
        Finding metadata = finding(Source.STATIC, Category.METADATA, RiskLevel.INFO, null, null);
        Finding dynamicProcess = finding(Source.DYNAMIC, Category.PROCESS, RiskLevel.HIGH, "a.Other", "run");
        Finding dynamicWithoutOrigin = finding(Source.DYNAMIC, Category.NETWORK, RiskLevel.MEDIUM, null, null);

        ScanReport report = build(List.of(staticFile, metadata), List.of(dynamicWithoutOrigin, dynamicProcess));

        assertTrue(report.confirmed().isEmpty());
        assertEquals(List.of(staticFile), report.staticOnly());
        assertEquals(List.of(dynamicProcess, dynamicWithoutOrigin), report.dynamicOnly());
        assertEquals(List.of(metadata), report.metadata());
        assertEquals(Verdict.SUSPICIOUS, report.verdict());
        assertEquals(1L, report.totals().get(RiskLevel.HIGH));
        assertEquals(1L, report.totals().get(RiskLevel.INFO));
    }

    @Test
    void sensitiveDataWithExfiltrationChannelIsDangerousWithoutRun() {
        ScanReport report = build(List.of(
                finding(Source.STATIC, Category.FILE, RiskLevel.HIGH, "a.Grabber", "collect"),
                finding(Source.STATIC, Category.NETWORK, RiskLevel.HIGH, "a.Sender", "send")), List.of());

        assertEquals(Verdict.DANGEROUS, report.verdict());
        assertTrue(report.reasons().get(0).contains("стилера"), report.reasons().toString());
    }

    @Test
    void verdictFollowsHighestRisk() {
        assertEquals(Verdict.CLEAN, build(List.of(
                finding(Source.STATIC, Category.REFLECTION, RiskLevel.LOW, "a.Mod", "x")), List.of()).verdict());
        assertEquals(Verdict.REVIEW, build(List.of(
                finding(Source.STATIC, Category.OBFUSCATION, RiskLevel.MEDIUM, "a.Mod", "x")), List.of()).verdict());
    }

    @Test
    void unverifiedModCannotBeClean() {
        ScanReport.UnverifiedMod unverified = ScanReport.UnverifiedMod.of("Fabric");
        List<Finding> findings = List.of(finding(Source.STATIC, Category.REFLECTION, RiskLevel.LOW, "a.Mod", "x"));

        ScanReport report = ReportBuilder.build(TARGET, findings, RUN, List.of(), unverified);

        assertEquals(Verdict.REVIEW, report.verdict());
        assertTrue(report.reasons().get(0).startsWith(ScanReport.UnverifiedMod.modTitle()), report.reasons().toString());
        assertEquals(unverified, report.unverified());
        // Without the mark the same set of findings stays "clean".
        assertEquals(Verdict.CLEAN, build(findings, List.of()).verdict());
    }

    @Test
    void unverifiedModKeepsStricterVerdict() {
        ScanReport report = ReportBuilder.build(TARGET,
                List.of(finding(Source.STATIC, Category.NETWORK, RiskLevel.HIGH, "a.Mod", "send")), RUN, List.of(),
                ScanReport.UnverifiedMod.of("Forge"));

        assertEquals(Verdict.SUSPICIOUS, report.verdict());
    }

    @Test
    void consoleTextReplacesCharactersMissingFromConsoleEncoding() {
        String text = "Вызов Runtime.exec() — запуск процесса…";

        assertEquals("Вызов Runtime.exec() - запуск процесса...", ConsoleText.forCharset(text, Charset.forName("IBM866")));
        assertEquals(text, ConsoleText.forCharset(text, Charset.forName("UTF-8")));
    }

    private static ScanReport build(List<Finding> staticFindings, List<Finding> dynamicFindings) {
        return ReportBuilder.build(TARGET, staticFindings, RUN, dynamicFindings);
    }

    private static Finding finding(Source source, Category category, RiskLevel risk, String className, String method) {
        return new Finding(source, category, risk, className, method, source + " " + category, List.of());
    }
}
