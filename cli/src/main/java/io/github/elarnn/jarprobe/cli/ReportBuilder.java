/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli;

import io.github.elarnn.jarprobe.cli.ScanReport.LibraryGroup;
import io.github.elarnn.jarprobe.cli.ScanReport.MethodCorrelation;
import io.github.elarnn.jarprobe.core.Category;
import io.github.elarnn.jarprobe.core.Finding;
import io.github.elarnn.jarprobe.core.Lang;
import io.github.elarnn.jarprobe.core.Libraries;
import io.github.elarnn.jarprobe.core.Libraries.Library;
import io.github.elarnn.jarprobe.core.RiskLevel;
import io.github.elarnn.jarprobe.core.Source;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Correlates static and dynamic findings by class and method and produces the verdict.
 *
 * A static finding is confirmed if the run showed behavior of the same category in the same method
 * (for obfuscation signs - class loading or reflection). Confirmation raises the risk one step:
 * the dangerous capability in the code is not just present but actually fires.
 *
 * Verdict: CRITICAL or "sensitive data + exfiltration channel" - dangerous, HIGH - suspicious,
 * MEDIUM - something to check, otherwise no threats found. For a mod that java -jar did not run,
 * "no threats found" is replaced by "something to check": an empty run proves nothing.
 */
final class ReportBuilder {

    private static final int MAX_REASONS = 5;
    private static final Comparator<RiskLevel> BY_RISK_DESC = Comparator.reverseOrder();

    /** Calls next to which anything else matters less: here code is created and started. */
    private static final Set<String> KEY_APIS = Set.of("defineClass", "defineHiddenClass",
            "ProcessBuilder.start", "Runtime.exec");

    /**
     * By risk, and at the same risk the calls that create and start code go first: among a hundred
     * MEDIUM findings defineClass and ProcessBuilder are what one looks for.
     */
    private static final Comparator<Finding> BY_RISK_THEN_KEY =
            Comparator.comparing(Finding::risk, BY_RISK_DESC)
                    .thenComparing(finding -> keyCapability(finding) ? 0 : 1);

    /** Library findings this quiet are noise and go into a group; HIGH and above stay in plain sight. */
    private static final RiskLevel MAX_COLLAPSED = RiskLevel.MEDIUM;

    private static final int MAX_EXAMPLES = 3;

    private record MethodKey(String className, String methodName) {
    }

    private record Reason(RiskLevel risk, String text) {
    }

    private ReportBuilder() {
    }

    static ScanReport build(ScanReport.Target target, List<Finding> staticFindings, ScanReport.Run run,
                            List<Finding> dynamicFindings) {
        return build(target, staticFindings, run, dynamicFindings, null);
    }

    /** @param unverified non-null for a mod that java -jar did not run: the verdict then cannot be "clean" */
    static ScanReport build(ScanReport.Target target, List<Finding> staticFindings, ScanReport.Run run,
                            List<Finding> dynamicFindings, ScanReport.UnverifiedMod unverified) {
        return build(target, staticFindings, run, dynamicFindings, unverified, Libraries.DEFAULT);
    }

    /** @param libraries packages that are not the own code of the jar; the tests pass their own list */
    static ScanReport build(ScanReport.Target target, List<Finding> staticFindings, ScanReport.Run run,
                            List<Finding> dynamicFindings, ScanReport.UnverifiedMod unverified,
                            List<Library> libraries) {
        return build(target, staticFindings, run, dynamicFindings, unverified, libraries, null);
    }

    /**
     * @param modClasses classes of the scanned jar for a run on a loader's server: what the server did without any of
     *                   them on the stack is not the mod's behaviour and goes into a summary; null - nothing is taken out
     */
    static ScanReport build(ScanReport.Target target, List<Finding> staticFindings, ScanReport.Run run,
                            List<Finding> dynamicFindings, ScanReport.UnverifiedMod unverified,
                            List<Library> libraries, Set<String> modClasses) {
        ScanReport.Bloat bloat = null;
        List<Finding> staticInput = new ArrayList<>();
        for (Finding finding : staticFindings) {
            // The note about library padding is not a finding but a remark about the whole archive.
            if (ReportSections.evidence(finding, "bloat=") != null) {
                bloat = bloat(finding);
            } else {
                staticInput.add(finding);
            }
        }
        if (bloat != null && bloat.self() != null) {
            // The jar is that library itself: what is not foreign gets no discount and no collapsing.
            String self = bloat.self();
            libraries = libraries.stream().filter(library -> !library.name().equals(self)).toList();
        }
        List<Finding> tunedStatic = RiskTuning.tune(staticInput, libraries);
        List<Finding> tunedDynamic = RiskTuning.tune(dynamicFindings, libraries);
        ScanReport.ServerActivity serverActivity = null;
        if (modClasses != null) {
            ServerNoise.Split dynamicSplit = ServerNoise.splitDynamic(tunedDynamic, modClasses);
            ServerNoise.Split staticSplit = ServerNoise.splitStatic(tunedStatic,
                    ServerNoise.definedClasses(dynamicSplit.server(), modClasses));
            serverActivity = ServerNoise.summarize(dynamicSplit.server(), staticSplit.server());
            tunedDynamic = dynamicSplit.mine();
            tunedStatic = staticSplit.mine();
        }

        List<Finding> metadata = new ArrayList<>();
        List<Finding> staticOnly = new ArrayList<>();
        Map<MethodKey, List<Finding>> staticByMethod = new LinkedHashMap<>();
        for (Finding finding : tunedStatic) {
            MethodKey key = key(finding);
            if (finding.category() == Category.METADATA) {
                metadata.add(finding);
            } else if (key == null) {
                staticOnly.add(finding);
            } else {
                staticByMethod.computeIfAbsent(key, k -> new ArrayList<>()).add(finding);
            }
        }

        List<Finding> dynamicOnly = new ArrayList<>();
        Map<MethodKey, List<Finding>> dynamicByMethod = new LinkedHashMap<>();
        for (Finding finding : tunedDynamic) {
            MethodKey key = key(finding);
            if (key != null && staticByMethod.containsKey(key)) {
                dynamicByMethod.computeIfAbsent(key, k -> new ArrayList<>()).add(finding);
            } else {
                dynamicOnly.add(finding);
            }
        }

        List<MethodCorrelation> confirmed = new ArrayList<>();
        staticByMethod.forEach((key, statics) -> {
            List<Finding> dynamics = dynamicByMethod.get(key);
            if (dynamics == null) {
                staticOnly.addAll(statics);
            } else {
                confirmed.add(new MethodCorrelation(key.className(), key.methodName(),
                        correlatedRisk(statics, dynamics), List.copyOf(statics), List.copyOf(dynamics)));
            }
        });
        confirmed.sort(Comparator.comparing(MethodCorrelation::risk, BY_RISK_DESC));
        staticOnly.sort(BY_RISK_THEN_KEY);
        dynamicOnly.sort(BY_RISK_THEN_KEY);

        List<Finding> all = Stream.concat(tunedStatic.stream(), tunedDynamic.stream()).toList();
        boolean stealer = looksLikeStealer(all);
        // The verdict is computed before the noise is collapsed: grouping changes the view, not the result.
        Verdict verdict = verdict(confirmed, staticOnly, dynamicOnly, stealer);
        if (unverified != null && verdict == Verdict.CLEAN) {
            verdict = Verdict.REVIEW;
        }
        List<LibraryGroup> groups = collapseLibraryNoise(staticOnly, libraries);
        return new ScanReport(target, verdict, reasons(confirmed, staticOnly, dynamicOnly, stealer, unverified, run), run,
                confirmed, staticOnly, dynamicOnly, metadata, totals(all), unverified, groups, bloat, serverActivity);
    }

    /**
     * Quiet findings from library packages leave the list and become one line per library with a counter.
     * Everything above MEDIUM stays where it was, and so do defineClass and the start of a process: a package
     * name proves nothing, and malicious code can call itself kotlin.internal just as easily.
     */
    private static List<LibraryGroup> collapseLibraryNoise(List<Finding> findings, List<Library> libraries) {
        Map<String, List<Finding>> collapsed = new LinkedHashMap<>();
        for (Iterator<Finding> it = findings.iterator(); it.hasNext(); ) {
            Finding finding = it.next();
            Library library = Libraries.of(finding.className(), libraries);
            if (library != null && finding.risk().compareTo(MAX_COLLAPSED) <= 0 && !keyCapability(finding)) {
                collapsed.computeIfAbsent(library.name(), name -> new ArrayList<>()).add(finding);
                it.remove();
            }
        }
        List<LibraryGroup> groups = new ArrayList<>();
        collapsed.forEach((library, group) -> {
            RiskLevel max = group.stream().map(Finding::risk).max(Comparator.naturalOrder()).orElseThrow();
            List<String> examples = group.stream().map(Finding::description).distinct().limit(MAX_EXAMPLES).toList();
            groups.add(new LibraryGroup(library, group.size(), max, examples));
        });
        groups.sort(Comparator.comparing(LibraryGroup::count).reversed());
        return groups;
    }

    private static ScanReport.Bloat bloat(Finding finding) {
        List<String> libraries = new ArrayList<>();
        for (String evidence : finding.evidence()) {
            if (evidence.startsWith("library=")) {
                libraries.add(evidence.substring("library=".length()));
            }
        }
        return new ScanReport.Bloat(number(finding, "libraryClasses="), number(finding, "totalClasses="), libraries,
                ReportSections.evidence(finding, "self="));
    }

    private static int number(Finding finding, String prefix) {
        String value = ReportSections.evidence(finding, prefix);
        try {
            return value == null ? 0 : Integer.parseInt(value);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static boolean keyCapability(Finding finding) {
        String api = ReportSections.evidence(finding, "api=");
        return api != null && KEY_APIS.stream().anyMatch(api::endsWith);
    }

    private static RiskLevel correlatedRisk(List<Finding> statics, List<Finding> dynamics) {
        RiskLevel risk = RiskLevel.INFO;
        for (Finding dynamic : dynamics) {
            risk = max(risk, dynamic.risk());
        }
        for (Finding finding : statics) {
            boolean confirmedByRun = dynamics.stream().anyMatch(dynamic -> confirms(finding, dynamic));
            risk = max(risk, confirmedByRun ? raise(finding.risk()) : finding.risk());
        }
        return risk;
    }

    private static boolean confirms(Finding staticFinding, Finding dynamicFinding) {
        if (staticFinding.category() == dynamicFinding.category()) {
            return true;
        }
        // A hidden class or a name assembled at runtime shows up as class loading or reflection.
        return staticFinding.category() == Category.OBFUSCATION
                && (dynamicFinding.category() == Category.CLASS_LOADING || dynamicFinding.category() == Category.REFLECTION);
    }

    /** A sensitive path (only SensitivePathRule produces HIGH FILE) and a way to send data out. */
    private static boolean looksLikeStealer(List<Finding> findings) {
        boolean sensitiveData = findings.stream()
                .anyMatch(f -> f.category() == Category.FILE && f.risk().compareTo(RiskLevel.HIGH) >= 0);
        boolean exfiltration = findings.stream()
                .anyMatch(f -> f.category() == Category.NETWORK
                        && (f.source() == Source.DYNAMIC || f.risk().compareTo(RiskLevel.HIGH) >= 0));
        return sensitiveData && exfiltration;
    }

    private static Verdict verdict(List<MethodCorrelation> confirmed, List<Finding> staticOnly,
                                   List<Finding> dynamicOnly, boolean stealer) {
        RiskLevel max = RiskLevel.INFO;
        for (MethodCorrelation correlation : confirmed) {
            max = max(max, correlation.risk());
        }
        for (Finding finding : staticOnly) {
            max = max(max, finding.risk());
        }
        for (Finding finding : dynamicOnly) {
            max = max(max, finding.risk());
        }
        if (stealer || max == RiskLevel.CRITICAL) {
            return Verdict.DANGEROUS;
        }
        return switch (max) {
            case HIGH -> Verdict.SUSPICIOUS;
            case MEDIUM -> Verdict.REVIEW;
            default -> Verdict.CLEAN;
        };
    }

    private static List<String> reasons(List<MethodCorrelation> confirmed, List<Finding> staticOnly,
                                        List<Finding> dynamicOnly, boolean stealer,
                                        ScanReport.UnverifiedMod unverified, ScanReport.Run run) {
        List<Reason> reasons = new ArrayList<>();
        for (MethodCorrelation correlation : confirmed) {
            Finding strongest = correlation.dynamicFindings().stream()
                    .max(Comparator.comparing(Finding::risk)).orElseThrow();
            reasons.add(new Reason(correlation.risk(), shortName(correlation.className()) + "."
                    + correlation.methodName() + Lang.t(": confirmed by the run - ", ": подтверждено запуском — ")
                    + strongest.description()));
        }
        for (Finding finding : staticOnly) {
            reasons.add(new Reason(finding.risk(), where(finding) + finding.description()
                    + Lang.t(" (did not show up in the run)", " (при запуске не проявилось)")));
        }
        for (Finding finding : dynamicOnly) {
            reasons.add(new Reason(finding.risk(), where(finding) + finding.description() + Lang.t(" (in the run)", " (при запуске)")));
        }

        List<String> result = new ArrayList<>();
        if (run != null && run.server() != null && run.server().fellBack()) {
            result.add(ScanReport.ServerMode.fallbackTitle() + ": " + run.server().fallbackReason());
        }
        if (unverified != null) {
            result.add(unverified.title() + Lang.t(" - the verdict rests on static analysis only",
                    " — вердикт опирается только на статический анализ"));
        }
        if (stealer) {
            result.add(Lang.t("Access to sensitive data and a sending channel in one jar - the typical scheme of a "
                    + "stealer", "Обращение к чувствительным данным и канал отправки в одном jar — типичная схема стилера"));
        }
        reasons.stream()
                .filter(reason -> reason.risk().compareTo(RiskLevel.MEDIUM) >= 0)
                .sorted(Comparator.comparing(Reason::risk, BY_RISK_DESC))
                .limit(MAX_REASONS - result.size())
                .forEach(reason -> result.add("[" + reason.risk() + "] " + reason.text()));
        if (result.isEmpty()) {
            result.add(Lang.t("No findings of level MEDIUM and higher", "Находок уровня MEDIUM и выше нет"));
        }
        return result;
    }

    private static Map<RiskLevel, Long> totals(List<Finding> findings) {
        Map<RiskLevel, Long> totals = new EnumMap<>(RiskLevel.class);
        for (RiskLevel level : RiskLevel.values()) {
            totals.put(level, findings.stream().filter(f -> f.risk() == level).count());
        }
        return totals;
    }

    private static MethodKey key(Finding finding) {
        return finding.className() == null || finding.methodName() == null
                ? null : new MethodKey(finding.className(), finding.methodName());
    }

    private static String where(Finding finding) {
        if (finding.className() == null) {
            return "";
        }
        return shortName(finding.className()) + (finding.methodName() != null ? "." + finding.methodName() : "") + ": ";
    }

    static String shortName(String className) {
        return className.substring(className.lastIndexOf('.') + 1);
    }

    private static RiskLevel raise(RiskLevel risk) {
        return risk == RiskLevel.CRITICAL ? risk : RiskLevel.values()[risk.ordinal() + 1];
    }

    private static RiskLevel max(RiskLevel a, RiskLevel b) {
        return a.compareTo(b) >= 0 ? a : b;
    }
}
