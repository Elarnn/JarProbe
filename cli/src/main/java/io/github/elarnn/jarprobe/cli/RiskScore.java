/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli;

import io.github.elarnn.jarprobe.core.*;
import java.util.List;
import static io.github.elarnn.jarprobe.cli.ReportSections.evidence;

/** Ordinal severity, not a probability. A chain is one signal regardless of repeated API calls. */
public record RiskScore(int points, Band band) {
    public enum Band { SAFE, LOW_RISK, SUSPICIOUS, HIGH_RISK, MALICIOUS }

    static RiskScore of(int points) {
        if (points < 0 || points > 100) throw new IllegalArgumentException("Invalid score");
        return new RiskScore(points, points < 15 ? Band.SAFE : points < 35 ? Band.LOW_RISK :
                points < 60 ? Band.SUSPICIOUS : points < 85 ? Band.HIGH_RISK : Band.MALICIOUS);
    }

    Verdict verdict() {
        return switch (band) {
            case SAFE -> Verdict.CLEAN;
            case LOW_RISK -> Verdict.REVIEW;
            case SUSPICIOUS -> Verdict.SUSPICIOUS;
            case HIGH_RISK, MALICIOUS -> Verdict.DANGEROUS;
        };
    }

    static RiskScore evaluate(List<ScanReport.MethodCorrelation> confirmed, List<Finding> statics,
                              List<Finding> dynamics, boolean incomplete) {
        int points = incomplete ? 15 : 0;
        for (var c : confirmed) {
            points = Math.max(points, base(c.risk()));
            for (var f : c.staticFindings()) points = Math.max(points, weight(f));
            for (var f : c.dynamicFindings()) points = Math.max(points, weight(f));
        }
        var active = new java.util.HashSet<String>();
        for (var f : statics) {
            if (f.category() == Category.NETWORK || f.category() == Category.PROCESS
                    || f.category() == Category.FILE && f.risk().compareTo(RiskLevel.MEDIUM) >= 0)
                active.add(f.className());
        }
        for (var f : statics) {
            int signal = weight(f);
            if (signal == 32 && active.contains(f.className())) signal = base(f.risk());
            points = Math.max(points, signal);
        }
        for (var f : dynamics) points = Math.max(points, weight(f));
        return of(points);
    }

    private static int base(RiskLevel risk) {
        return switch (risk) {
            case INFO -> 0;
            case LOW -> 6;
            case MEDIUM -> 22;
            case HIGH -> 45;
            case CRITICAL -> 90;
        };
    }

    static int weight(Finding f) {
        if (f.source() != Source.STATIC) return base(f.risk());
        if ("KNOWN_HASH".equals(evidence(f,"hypothesis="))) return 100;
        if ("SECRET_SEND".equals(evidence(f,"chain="))) return 98;
        if ("NETWORK_CLASS".equals(evidence(f,"chain="))) return 82;
        if ("DOWNLOAD_EXEC".equals(evidence(f,"chain="))) return 88;
        if (f.risk() == RiskLevel.CRITICAL) return 90;
        String hypothesis = evidence(f,"hypothesis=");
        if ("FAMILY_PROFILE".equals(hypothesis)) return 74;
        if ("INFECTED_MOD".equals(hypothesis)) return 78;
        if (("STEALER".equals(hypothesis) || "BACKDOOR".equals(hypothesis))
                && (evidence(f,"indicators=") != null || "package".equals(evidence(f,"scope=")))) return 72;
        String api = evidence(f,"api=");
        if (f.risk() == RiskLevel.MEDIUM && f.category() == Category.OBFUSCATION
                && (evidence(f,"totalNames=") != null || evidence(f,"nameSource=") != null)) return 12;
        if (f.risk() == RiskLevel.MEDIUM && f.category() == Category.OBFUSCATION
                && "hexDigest".equals(evidence(f,"encoding="))) return 12;
        String location = evidence(f,"location=");
        boolean nested = location != null && location.indexOf("!/") != location.lastIndexOf("!/");
        if (api != null && f.category() == Category.CLASS_LOADING && api.endsWith(".defineClass")
                && f.risk() == RiskLevel.HIGH && (nested || api.equals("java.lang.invoke.MethodHandles$Lookup.defineClass")))
            return 32;
        return base(f.risk());
    }
}
