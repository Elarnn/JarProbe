/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli;

import io.github.elarnn.jarprobe.cli.ForcedExecutor.MethodRef;
import io.github.elarnn.jarprobe.core.Category;
import io.github.elarnn.jarprobe.core.Finding;
import io.github.elarnn.jarprobe.core.RiskLevel;
import io.github.elarnn.jarprobe.core.Source;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Stage 8: code that does not fire on an ordinary run is made to fire by a time shift
 * (date gate) and a forced call (event handler). Findings of such passes are marked
 * as forced execution (evidence trigger=...).
 */
class ForcedExecutionTest {

    private static final Path SAMPLES_DIR = Path.of(System.getProperty("jarprobe.samplesDir"));
    private static final String SAMPLES = "io.github.elarnn.jarprobe.samples.";
    // The same date as in DateBombSample.
    private static final long TRIGGER_EPOCH_MILLI = Instant.parse("2100-01-01T00:00:00Z").toEpochMilli();

    @TempDir
    Path workRoot;

    @Test
    void dateBombStaysDormantOnNormalRun() throws Exception {
        DynamicRunner.Result result = new DynamicRunner(workRoot).run(sample("date-bomb-sample"), Duration.ofSeconds(30));

        assertEquals(0, result.run().exitCode());
        assertTrue(network(result.findings()).isEmpty(), result.findings().toString());
    }

    @Test
    void dateBombTriggeredByTimeShift() throws Exception {
        long offset = TRIGGER_EPOCH_MILLI - System.currentTimeMillis() + Duration.ofDays(1).toMillis();

        DynamicRunner.Result result = new DynamicRunner(workRoot)
                .run(sample("date-bomb-sample"), Duration.ofSeconds(30), offset);

        Finding connect = only(network(result.findings()));
        assertEquals(Source.DYNAMIC, connect.source());
        assertEquals(RiskLevel.MEDIUM, connect.risk());
        assertEquals(SAMPLES + "datebomb.DateBombSample", connect.className());
        assertEquals("main", connect.methodName());
        assertEquals("timeShift", trigger(connect).orElseThrow());
    }

    @Test
    void eventHandlerNotCalledOnNormalRun() throws Exception {
        DynamicRunner.Result result = new DynamicRunner(workRoot).run(sample("event-mod-sample"), Duration.ofSeconds(30));

        assertEquals(0, result.run().exitCode());
        assertTrue(network(result.findings()).isEmpty(), result.findings().toString());
    }

    @Test
    void eventHandlerTriggeredByForcedInvocation() throws Exception {
        MethodRef handler = new MethodRef(SAMPLES + "eventmod.EventModSample", "onPlayerJoin");

        List<Finding> findings = ForcedExecutor.run(sample("event-mod-sample"), List.of(handler),
                new ForcedExecutor.Options(Duration.ofSeconds(30), 0, workRoot));

        Finding connect = only(network(findings));
        assertEquals(SAMPLES + "eventmod.EventModSample", connect.className());
        assertEquals("onPlayerJoin", connect.methodName());
        assertTrue(trigger(connect).orElseThrow().startsWith("forced"), connect.evidence().toString());
    }

    @Test
    void suspiciousMethodsAreTakenFromStaticFindingsExceptMetadata() {
        List<Finding> staticFindings = List.of(
                finding(Category.NETWORK, "a.Mod", "connect"),
                finding(Category.NETWORK, "a.Mod", "connect"),
                finding(Category.FILE, "a.Mod", "save"),
                finding(Category.METADATA, "a.Mod", "ignored"),
                finding(Category.OBFUSCATION, "a.Other", null));

        List<MethodRef> methods = ForcedExecutor.suspiciousMethods(staticFindings);

        assertEquals(List.of(
                new MethodRef("a.Mod", "connect"),
                new MethodRef("a.Mod", "save")), methods);
    }

    @Test
    void forcedRunWithoutMethodsOrShiftDoesNothing() throws Exception {
        List<Finding> findings = ForcedExecutor.run(sample("event-mod-sample"), List.of(),
                new ForcedExecutor.Options(Duration.ofSeconds(30), 0, workRoot));

        assertTrue(findings.isEmpty(), findings.toString());
    }

    private static Path sample(String name) {
        return SAMPLES_DIR.resolve(name + ".jar");
    }

    private static List<Finding> network(List<Finding> findings) {
        return findings.stream().filter(f -> f.category() == Category.NETWORK).toList();
    }

    private static Finding only(List<Finding> findings) {
        assertFalse(findings.isEmpty(), "ожидалась находка, но их нет");
        assertEquals(1, findings.size(), findings.toString());
        return findings.get(0);
    }

    private static Optional<String> trigger(Finding finding) {
        return finding.evidence().stream()
                .filter(e -> e.startsWith("trigger="))
                .map(e -> e.substring("trigger=".length()))
                .findFirst();
    }

    private static Finding finding(Category category, String className, String methodName) {
        return new Finding(Source.STATIC, category, RiskLevel.LOW, className, methodName, category.name(), List.of());
    }
}
