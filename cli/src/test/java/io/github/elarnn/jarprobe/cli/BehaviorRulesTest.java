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
import io.github.elarnn.jarprobe.staticanalysis.rules.DeadDropHosts.HostPattern;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Rules over the sequence of recorded events. The addresses here are fake and come from the configuration;
 * nothing is launched and no connection is opened.
 */
class BehaviorRulesTest {

    private static final String B = String.valueOf((char) 92);

    private static final List<HostPattern> FAKE_DROPS = List.of(
            HostPattern.of("^jarprobe-fake-paste\\.invalid$", RiskLevel.HIGH, "фейковый паста-сервис"));

    @Test
    void connectionToADropHostBecomesAFinding() {
        List<Finding> derived = BehaviorRules.derive(List.of(
                connect("jarprobe-fake-paste.invalid"),
                connect("jarprobe-fake-paste.invalid"),
                connect("maven.fabricmc.org")), FAKE_DROPS);

        assertEquals(1, derived.size(), derived.toString());
        Finding drop = derived.get(0);
        assertEquals(RiskLevel.HIGH, drop.risk());
        assertEquals(Category.NETWORK, drop.category());
        assertEquals("a.Mod", drop.className());
        assertTrue(drop.description().contains("фейковый паста-сервис"), drop.description());
        assertEquals("DEAD_DROP_CONNECT", ReportSections.evidence(drop, "derived="));
    }

    @Test
    void connectivityCheckRightBeforeARelaunchIsAFinding() {
        List<Finding> derived = BehaviorRules.derive(List.of(
                connect("1.1.1.1"),
                connect("8.8.8.8"),
                relaunch()), FAKE_DROPS);

        assertEquals(1, derived.size(), derived.toString());
        Finding check = derived.get(0);
        assertEquals(RiskLevel.HIGH, check.risk());
        assertEquals(Category.PROCESS, check.category());
        assertEquals("CONNECTIVITY_CHECK_BEFORE_RELAUNCH", ReportSections.evidence(check, "derived="));
        assertEquals("java -jar mod.jar -restarted", ReportSections.evidence(check, "relaunch="));
    }

    @Test
    void aResolverWithoutARelaunchAndARelaunchWithoutAResolverAreNotFindings() {
        assertTrue(BehaviorRules.derive(List.of(connect("1.1.1.1")), FAKE_DROPS).isEmpty());
        assertTrue(BehaviorRules.derive(List.of(relaunch()), FAKE_DROPS).isEmpty());
        // The restart argument by itself says nothing: an honest launcher restarts a JVM too.
        assertTrue(BehaviorRules.derive(List.of(connect("maven.fabricmc.org"), relaunch()), FAKE_DROPS).isEmpty());
    }

    @Test
    void unrelatedResolverProbesCannotConfirmRelaunch() {
        Finding probe = connect("1.1.1.1");
        assertTrue(BehaviorRules.derive(List.of(relaunch(), probe)).isEmpty());
        for (String evidence : List.of("2 00:00:01", "1 00:00:31", "1 00:00:00")) {
            String[] parts = evidence.split(" ");
            Finding restart = new Finding(Source.DYNAMIC, Category.PROCESS, RiskLevel.HIGH, "Mod", "main",
                    "restart", List.of("event=SELF_RELAUNCH", "pid=" + parts[0],
                    "time=2026-01-01T" + parts[1] + "Z"));
            assertEquals(parts[1].equals("00:00:00") ? 1 : 0, BehaviorRules.derive(List.of(probe, restart)).size());
        }
    }

    @Test
    void aForeignProgramFromAUserPlaceIsCritical() {
        String foreign = "[C:" + B + "Users" + B + "x" + B + "AppData" + B + "Roaming" + B + "NtProfileIndex" + B + "python.exe, -c, 1]";
        List<Finding> derived = BehaviorRules.derive(List.of(start(foreign), start(foreign)), FAKE_DROPS);

        assertEquals(1, derived.size(), derived.toString());
        assertEquals(RiskLevel.CRITICAL, derived.get(0).risk());
        assertEquals("FOREIGN_PROGRAM_FROM_USER_PLACE", ReportSections.evidence(derived.get(0), "derived="));
    }

    @Test
    void javaAndBareProgramNamesAreNotForeignPrograms() {
        assertTrue(BehaviorRules.derive(List.of(
                start("[C:" + B + "Users" + B + "x" + B + "AppData" + B + "Roaming" + B + ".minecraft" + B + "runtime" + B + "bin" + B + "javaw.exe, -version]"),
                start("[java, -version]"),
                start("[python, -c, 1]"),
                start("[C:" + B + "Windows" + B + "System32" + B + "tasklist.exe]")), FAKE_DROPS).isEmpty());
    }

    private static Finding start(String command) {
        return new Finding(Source.DYNAMIC, Category.PROCESS, RiskLevel.HIGH, "a.Mod", "start",
                "Запуск процесса", List.of("event=PROCESS_START", "command=" + command));
    }

    private static Finding connect(String host) {
        return new Finding(Source.DYNAMIC, Category.NETWORK, RiskLevel.MEDIUM, "a.Mod", "send",
                "соединение с " + host,
                List.of("event=NETWORK_CONNECT", "host=" + host, "port=443", "pid=1", "time=2026-01-01T00:00:00Z"));
    }

    private static Finding relaunch() {
        return new Finding(Source.DYNAMIC, Category.PROCESS, RiskLevel.HIGH, "a.Mod", "start",
                "перезапуск в новой JVM",
                List.of("event=SELF_RELAUNCH", "pid=1", "time=2026-01-01T00:00:01Z", "command=java -jar mod.jar -restarted"));
    }
}
