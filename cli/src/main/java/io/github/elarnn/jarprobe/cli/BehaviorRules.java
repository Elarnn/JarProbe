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
import io.github.elarnn.jarprobe.staticanalysis.rules.DeadDropHosts;
import io.github.elarnn.jarprobe.staticanalysis.rules.DeadDropHosts.HostPattern;

import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.HashMap;
import java.util.Map;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Findings that are not visible in a single event but are visible in the run as a whole: where the program
 * went and what it did right after. The agent records facts, these rules read the sequence of facts.
 */
final class BehaviorRules {

    private static final Duration PROBE_WINDOW = Duration.ofSeconds(30);

    /** Resolvers to which programs knock just to find out whether there is internet at all. */
    private static final Set<String> PUBLIC_DNS = Set.of("1.1.1.1", "1.0.0.1", "8.8.8.8", "8.8.4.4",
            "9.9.9.9", "149.112.112.112", "208.67.222.222", "208.67.220.220", "94.140.14.14");

    /** Places a program has no business running from if a mod put it there: the profile, temp and downloads. */
    private static final List<String> USER_PLACES = List.of("/appdata/", "/temp/", "/tmp/", "/programdata/",
            "/downloads/", "/.cache/", "/.local/", "/.config/");

    /** Java itself is what a launcher starts; anything else from a user place is somebody else's program. */
    private static final Set<String> JAVA_NAMES = Set.of("java", "java.exe", "javaw", "javaw.exe");

    private BehaviorRules() {
    }

    static List<Finding> derive(List<Finding> dynamicFindings) {
        return derive(dynamicFindings, DeadDropHosts.DEFAULT);
    }

    /** @param deadDropHosts addresses of the next stage; the tests pass fake ones here */
    static List<Finding> derive(List<Finding> dynamicFindings, List<HostPattern> deadDropHosts) {
        List<Finding> derived = new ArrayList<>();
        Set<String> seenHosts = new LinkedHashSet<>();
        Map<String, Map<String, Instant>> probes = new HashMap<>();
        Set<String> probedResolvers = new LinkedHashSet<>();
        Set<String> foreignLaunches = new LinkedHashSet<>();
        Finding relaunch = null;

        for (Finding finding : dynamicFindings) {
            String host = ReportSections.evidence(finding, "host=");
            String pid = ReportSections.evidence(finding, "pid=");
            String event = ReportSections.evidence(finding, "event=");
            Instant time = "NETWORK_CONNECT".equals(event) || "SELF_RELAUNCH".equals(event)
                    ? timestamp(finding) : null;
            if (!"NETWORK_CONNECT".equals(event) || "-1".equals(ReportSections.evidence(finding, "port="))) {
                host = null;
            }
            if (host != null && PUBLIC_DNS.contains(host) && time != null && pid != null) {
                probes.computeIfAbsent(pid, ignored -> new java.util.LinkedHashMap<>())
                        .put(host + ":" + ReportSections.evidence(finding, "port="), time);
            }
            if (host != null && seenHosts.add(host)) {
                HostPattern match = DeadDropHosts.inHost(host, deadDropHosts);
                if (match != null) {
                    derived.add(new Finding(Source.DYNAMIC, Category.NETWORK, match.risk(),
                            finding.className(), finding.methodName(),
                            Lang.t("In the run the code connected to an address the next stage is usually taken from (",
                                    "При запуске код соединился с адресом, откуда обычно берут следующую стадию (")
                                    + match.description() + "): " + host,
                            List.of("host=" + host, "pattern=" + match.pattern().pattern(),
                                    "derived=DEAD_DROP_CONNECT")));
                }
            }
            String command = "PROCESS_START".equals(ReportSections.evidence(finding, "event="))
                    ? ReportSections.evidence(finding, "command=") : null;
            String program = foreignProgram(command);
            if (program != null && foreignLaunches.add(program)) {
                derived.add(new Finding(Source.DYNAMIC, Category.PROCESS, RiskLevel.CRITICAL,
                        finding.className(), finding.methodName(),
                        Lang.t("Start of a foreign interpreter or a program from the user's folder: " + program
                                        + " - this is how code brought along is run outside the JVM",
                                "Запуск постороннего интерпретатора или программы из каталога пользователя: " + program
                                        + " — так запускают принесённый с собой код вне JVM"),
                        List.of("program=" + program, "command=" + command, "derived=FOREIGN_PROGRAM_FROM_USER_PLACE")));
            }
            if ("SELF_RELAUNCH".equals(event) && pid != null && time != null && relaunch == null) {
                for (var probe : probes.getOrDefault(pid, Map.of()).entrySet()) {
                    if (!probe.getValue().isAfter(time)
                            && Duration.between(probe.getValue(), time).compareTo(PROBE_WINDOW) <= 0) {
                        probedResolvers.add(probe.getKey());
                        relaunch = finding;
                    }
                }
            }
        }

        // Checking the internet and immediately starting a second JVM: that is how the next stage is prepared.
        if (relaunch != null && !probedResolvers.isEmpty()) {
            List<String> evidence = new ArrayList<>();
            probedResolvers.forEach(resolver -> evidence.add("resolver=" + resolver));
            evidence.add("pid=" + ReportSections.evidence(relaunch, "pid="));
            evidence.add("relaunch=" + ReportSections.evidence(relaunch, "command="));
            evidence.add("derived=CONNECTIVITY_CHECK_BEFORE_RELAUNCH");
            derived.add(new Finding(Source.DYNAMIC, Category.PROCESS, RiskLevel.HIGH,
                    relaunch.className(), relaunch.methodName(),
                    Lang.t("A connectivity check against public DNS (" + String.join(", ", probedResolvers)
                                    + ") and a self-relaunch in a new JVM - this is how the start of the next stage is "
                                    + "prepared",
                            "Проверка связи с публичным DNS (" + String.join(", ", probedResolvers)
                                    + ") и самоперезапуск в новой JVM — так готовят запуск следующей стадии"), evidence));
        }
        return derived;
    }

    private static Instant timestamp(Finding finding) {
        String time = ReportSections.evidence(finding, "time=");
        try {
            return time == null ? null : Instant.parse(time);
        } catch (DateTimeParseException ignored) {
            return null;
        }
    }

    /** The program of a command if it is not Java and lies in a user place, otherwise null. */
    static String foreignProgram(String command) {
        if (command == null) {
            return null;
        }
        String line = command.trim();
        if (line.startsWith("[")) {
            line = line.substring(1);
        }
        int end = line.indexOf(", ");
        String program = (end < 0 ? line.replaceAll("\\]$", "") : line.substring(0, end)).trim();
        String path = program.replace('\\', '/').toLowerCase(Locale.ROOT);
        String name = path.substring(path.lastIndexOf('/') + 1);
        if (name.isEmpty() || JAVA_NAMES.contains(name)) {
            return null;
        }
        // A bare name is looked up on PATH and is not in a user place; a slash is the only evidence of a location.
        return USER_PLACES.stream().anyMatch(place -> path.contains(place)) ? program : null;
    }
}
