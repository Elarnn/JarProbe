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
                List.of(new Finding(Source.STATIC, Category.NETWORK, RiskLevel.MEDIUM, "a.Mod", "send",
                        "socket", List.of("api=java.net.Socket.connect"))),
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
    void sameMethodDifferentBehaviourIsNotConfirmation() {
        ScanReport report = build(
                List.of(finding(Source.STATIC, Category.NETWORK, RiskLevel.LOW, "a.Mod", "init")),
                List.of(finding(Source.DYNAMIC, Category.FILE, RiskLevel.LOW, "a.Mod", "init")));

        assertTrue(report.confirmed().isEmpty());
        assertEquals(1, report.staticOnly().size());
        assertEquals(1, report.dynamicOnly().size());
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
    void unrelatedStaticFindingsAreNotProofOfTheft() {
        ScanReport report = build(List.of(
                finding(Source.STATIC, Category.FILE, RiskLevel.HIGH, "a.Grabber", "collect"),
                finding(Source.STATIC, Category.NETWORK, RiskLevel.HIGH, "a.Sender", "send")), List.of());

        assertEquals(Verdict.SUSPICIOUS, report.verdict());
    }

    @Test
    void unrelatedReadsAndLocalConnectionsCannotConfirmAPath() {
        Finding path = new Finding(Source.STATIC, Category.FILE, RiskLevel.HIGH, "Mod", "init", "literal",
                List.of("string=launcher_profiles.json", "pattern=launcher"));
        Finding read = new Finding(Source.DYNAMIC, Category.FILE, RiskLevel.LOW, "Mod", "init", "read",
                List.of("event=FILE_READ", "path=config/options.json"));
        Finding socket = new Finding(Source.DYNAMIC, Category.NETWORK, RiskLevel.MEDIUM, "Mod", "rpc", "rpc",
                List.of("event=NETWORK_CONNECT", "host=localhost"));
        ScanReport report = build(List.of(path), List.of(read, socket));
        assertEquals(Verdict.REVIEW, report.verdict());
        assertTrue(report.confirmed().isEmpty());
    }

    @Test
    void sensitiveReadIsVisibleEvenWithoutAStaticString() {
        Finding read = new Finding(Source.DYNAMIC, Category.FILE, RiskLevel.LOW, "Mod", "init", "read",
                List.of("event=FILE_READ_WRITE", "path=C:\\test\\launcher_accounts.json"));
        assertEquals(Verdict.SUSPICIOUS, build(List.of(), List.of(read)).verdict());
        Finding write = new Finding(Source.DYNAMIC, Category.FILE, RiskLevel.LOW, "Mod", "init", "write",
                List.of("event=FILE_WRITE", "path=C:\\test\\launcher_accounts.json"));
        assertEquals(Verdict.CLEAN, build(List.of(), List.of(write)).verdict());
    }

    @Test
    void socketCannotProveWebhookAndIpcIsNotAnExternalConnection() {
        Finding webhook = new Finding(Source.STATIC, Category.NETWORK, RiskLevel.HIGH, "Mod", "init",
                "webhook", List.of("string=https://example.invalid/webhook"));
        for (String endpoint : List.of("host=localhost", "host=example.org")) {
            Finding connect = new Finding(Source.DYNAMIC, Category.NETWORK, RiskLevel.MEDIUM, "Mod", "init",
                    "socket", List.of("event=NETWORK_CONNECT", endpoint));
            assertEquals(Verdict.SUSPICIOUS, build(List.of(webhook), List.of(connect)).verdict());
        }
        Finding ipc = new Finding(Source.DYNAMIC, Category.NETWORK, RiskLevel.MEDIUM, "Mod", "init", "IPC",
                List.of("event=NETWORK_CONNECT", "host=C:\\Temp\\socket", "port=-1"));
        assertEquals(Verdict.CLEAN, build(List.of(), List.of(ipc)).verdict());
        assertTrue(!RiskTuning.local("localhost.example.org") && !RiskTuning.local("10.example.org"));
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
