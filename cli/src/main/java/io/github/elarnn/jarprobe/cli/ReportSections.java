/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli;

import io.github.elarnn.jarprobe.cli.ScanReport.MethodCorrelation;
import io.github.elarnn.jarprobe.core.Finding;
import io.github.elarnn.jarprobe.core.Lang;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Breakdown of the report into sections for display: shared by the HTML report and the GUI. */
public final class ReportSections {

    private ReportSections() {
    }

    /** All dynamic findings (linked and unlinked) by time from evidence time=; those without time go last. */
    public static List<Finding> timeline(ScanReport report) {
        List<Finding> dynamic = new ArrayList<>();
        for (MethodCorrelation c : report.confirmed()) {
            dynamic.addAll(c.dynamicFindings());
        }
        dynamic.addAll(report.dynamicOnly());
        dynamic.sort(Comparator.comparing(ReportSections::timeKey));
        return dynamic;
    }

    /**
     * An event and how many times it repeated. An agent records every call, and a loop of a thousand
     * Class.forName calls is one fact about the program, not a thousand findings: such a timeline is
     * unreadable, and in the window it is also slow.
     */
    public record Repeated(Finding finding, int count) {
    }

    /**
     * Identical events into one line with a counter. Identical means the same risk, category, description,
     * dump and process; the first occurrence is kept, so the order in time does not change.
     */
    public static List<Repeated> collapse(List<Finding> findings) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        Map<String, Finding> first = new LinkedHashMap<>();
        for (Finding finding : findings) {
            String key = finding.risk() + "|" + finding.category() + "|" + finding.description()
                    + "|" + evidence(finding, "dump=") + "|" + evidence(finding, "pid=");
            counts.merge(key, 1, Integer::sum);
            first.putIfAbsent(key, finding);
        }
        List<Repeated> collapsed = new ArrayList<>();
        first.forEach((key, finding) -> collapsed.add(new Repeated(finding, counts.get(key))));
        return collapsed;
    }

    /** Events of one process; label null - there was only one process in the run and nothing to label. */
    public record ProcessGroup(String label, List<Finding> events) {
    }

    /**
     * Timeline by process (stage 12): the main process first, then child JVMs in order of appearance,
     * within a group - by time. If there is one process (or the agent gave no pid), there is one group and no label.
     */
    public static List<ProcessGroup> timelineByProcess(ScanReport report) {
        List<Finding> events = timeline(report);
        Map<String, String> labels = processLabels(report);
        if (labels.isEmpty()) {
            return List.of(new ProcessGroup(null, events));
        }
        Map<String, List<Finding>> byLabel = new LinkedHashMap<>();
        labels.values().forEach(label -> byLabel.put(label, new ArrayList<>()));
        for (Finding event : events) {
            String label = labels.get(evidence(event, "pid="));
            byLabel.computeIfAbsent(label == null ? Lang.t("unknown process", "неизвестный процесс") : label, key -> new ArrayList<>()).add(event);
        }
        List<ProcessGroup> groups = new ArrayList<>();
        byLabel.forEach((label, group) -> {
            if (!group.isEmpty()) {
                groups.add(new ProcessGroup(label, group));
            }
        });
        return groups;
    }

    /**
     * pid -> process label: «основной процесс (pid 10)», «дочерний процесс 1 (pid 20)». Empty if
     * there are no events from several processes. The main one goes first, children are numbered by the time of their first event.
     */
    public static Map<String, String> processLabels(ScanReport report) {
        Map<String, String> roles = new LinkedHashMap<>();
        for (Finding event : timeline(report)) {
            String pid = evidence(event, "pid=");
            if (pid != null) {
                roles.putIfAbsent(pid, evidence(event, "role="));
            }
        }
        if (roles.size() < 2) {
            return Map.of();
        }
        Map<String, String> labels = new LinkedHashMap<>();
        roles.forEach((pid, role) -> {
            if (!"child".equals(role)) {
                labels.put(pid, Lang.t("main process (pid ", "основной процесс (pid ") + pid + ")");
            }
        });
        int number = 0;
        for (Map.Entry<String, String> role : roles.entrySet()) {
            if ("child".equals(role.getValue())) {
                labels.put(role.getKey(), Lang.t("child process ", "дочерний процесс ") + ++number + " (pid " + role.getKey() + ")");
            }
        }
        return labels;
    }

    /** All static findings: first those linked to the run, then the rest. */
    public static List<Finding> staticFindings(ScanReport report) {
        List<Finding> statics = new ArrayList<>();
        for (MethodCorrelation c : report.confirmed()) {
            statics.addAll(c.staticFindings());
        }
        statics.addAll(report.staticOnly());
        return statics;
    }

    /** Value of the first evidence of the form "prefix..." without the prefix; null if there is none. */
    public static String evidence(Finding finding, String prefix) {
        return finding.evidence().stream()
                .filter(e -> e.startsWith(prefix))
                .map(e -> e.substring(prefix.length()))
                .findFirst()
                .orElse(null);
    }

    /** Call stack frames (evidence "at ...") without the "at " prefix. */
    public static List<String> stackFrames(Finding finding) {
        List<String> frames = new ArrayList<>();
        for (String e : finding.evidence()) {
            if (e.startsWith("at ")) {
                frames.add(e.substring("at ".length()));
            }
        }
        return frames;
    }

    /** Time from an ISO instant without date and zone: 2026-01-01T12:00:01.5Z -> 12:00:01.5. */
    public static String shortTime(String isoInstant) {
        int t = isoInstant.indexOf('T');
        int z = isoInstant.indexOf('Z');
        if (t >= 0 && z > t) {
            return isoInstant.substring(t + 1, z);
        }
        return isoInstant;
    }

    private static Instant timeKey(Finding finding) {
        String time = evidence(finding, "time=");
        if (time != null) {
            try {
                return Instant.parse(time);
            } catch (RuntimeException ignored) {
                // to the end
            }
        }
        return Instant.MAX;
    }
}
