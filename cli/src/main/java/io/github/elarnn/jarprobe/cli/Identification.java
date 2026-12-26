/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli;

import io.github.elarnn.jarprobe.core.Finding;
import java.util.*;
import static io.github.elarnn.jarprobe.cli.ReportSections.evidence;
import static io.github.elarnn.jarprobe.core.Lang.t;

/** Exact labels, independent profile matches and execution status stay separate. */
public record Identification(String exactFamily, String reference, List<String> profiles,
                             List<Assessment.Kind> threats, String execution) {
    static Identification of(ScanReport report) {
        String exact = null, source = null;
        var profiles = new TreeSet<String>();
        for (Finding finding : report.staticOnly()) {
            String name = evidence(finding,"family=");
            if (name == null) continue;
            String kind = evidence(finding,"hypothesis=");
            if ("KNOWN_HASH".equals(kind)) {
                exact = name;
                source = evidence(finding,"reference=");
            } else if ("FAMILY_PROFILE".equals(kind)) profiles.add(name);
        }
        var threats = report.assessment().threats().stream().map(Assessment.Threat::kind)
                .filter(k -> k != Assessment.Kind.KNOWN_HASH && k != Assessment.Kind.FAMILY_PROFILE).toList();
        String run = report.run()!=null && report.run().executed() ? "EXECUTED"
                : exact!=null ? "BLOCKED" : "NOT_RUN";
        return new Identification(exact,source,List.copyOf(profiles),threats,run);
    }

    public String familyLabel() {
        if (exactFamily!=null) return exactFamily+" · SHA-256";
        if (!profiles.isEmpty()) return String.join(", ",profiles)+" · "+t("tentative","гипотеза");
        return "—";
    }

    public List<String> lines() {
        var lines = new ArrayList<String>();
        if (exactFamily!=null) lines.add(t("Exact SHA-256 match · ","Точное совпадение SHA-256 · ")+exactFamily);
        if (!profiles.isEmpty()) lines.add(t("Static profile · tentative · ","Профиль по коду · гипотеза · ")+String.join(", ",profiles));
        if (!threats.isEmpty()) lines.add(t("Indicators · ","Признаки · ")+String.join(", ",threats.stream()
                .map(Assessment::title).toList()));
        if (reference!=null) lines.add(t("Source · ","Источник · ")+reference);
        if (exactFamily!=null || !profiles.isEmpty() || !threats.isEmpty()) lines.add(switch (execution) {
            case "BLOCKED" -> t("Execution blocked by SHA-256","Запуск заблокирован по SHA-256");
            case "EXECUTED" -> t("Dynamic run performed","Динамический запуск выполнен");
            default -> t("No execution","Файл не запускался");
        });
        return List.copyOf(lines);
    }
}
