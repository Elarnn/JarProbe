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
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Correlates static and dynamic findings by class and method and produces the verdict.
 *
 * Only compatible observations confirm capabilities. A connection is not proof of data transfer.
 * A mod that could not be verified receives at least REVIEW.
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

    private record Reason(RiskLevel risk, String text, int priority) {
        Reason(RiskLevel risk, String text) { this(risk, text, 0); }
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
        return build(target, staticFindings, run, dynamicFindings, unverified, libraries, null, null);
    }

    /**
     * @param modClasses  classes of the scanned jar for a run on a loader's server: what the server did without any of
     *                    them on the stack is not the mod's behaviour and goes into a summary; null - nothing is taken out
     * @param gameClasses classes that server came with: the loader reading one of them for the mod is its own work too
     */
    static ScanReport build(ScanReport.Target target, List<Finding> staticFindings, ScanReport.Run run,
                            List<Finding> dynamicFindings, ScanReport.UnverifiedMod unverified,
                            List<Library> libraries, Set<String> modClasses, Set<String> gameClasses) {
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
            ServerNoise.Split dynamicSplit = ServerNoise.splitDynamic(tunedDynamic, modClasses, gameClasses);
            ServerNoise.Split staticSplit = ServerNoise.splitStatic(tunedStatic,
                    ServerNoise.definedClasses(dynamicSplit, modClasses));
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
            List<Finding> dynamics = dynamicByMethod.getOrDefault(key, List.of());
            List<Finding> matched = new ArrayList<>();
            Set<Finding> used = new HashSet<>();
            for (Finding finding : statics) {
                boolean paired = false;
                for (Finding event : dynamics) {
                    if (confirms(finding, event)) {
                        paired = true;
                        used.add(event);
                    }
                }
                (paired ? matched : staticOnly).add(finding);
            }
            List<Finding> events = new ArrayList<>();
            for (Finding event : dynamics) {
                (used.contains(event) ? events : dynamicOnly).add(event);
            }
            if (!matched.isEmpty()) {
                confirmed.add(new MethodCorrelation(key.className(), key.methodName(),
                        correlatedRisk(matched, events), List.copyOf(matched), List.copyOf(events)));
            }
        });
        confirmed.sort(Comparator.comparing(MethodCorrelation::risk, BY_RISK_DESC));
        staticOnly.sort(BY_RISK_THEN_KEY);
        dynamicOnly.sort(BY_RISK_THEN_KEY);

        List<Finding> all = Stream.concat(tunedStatic.stream(), tunedDynamic.stream()).toList();
        // The verdict is computed before the noise is collapsed: grouping changes the view, not the result.
        var assessment = Assessment.of(run, unverified, confirmed, staticOnly, dynamicOnly);
        Verdict verdict = assessment.score().verdict();
        List<LibraryGroup> groups = collapseLibraryNoise(staticOnly, libraries);
        return new ScanReport(target, verdict, reasons(confirmed, staticOnly, dynamicOnly, unverified, run), run,
                confirmed, staticOnly, dynamicOnly, metadata, totals(all), unverified, groups, bloat, serverActivity, assessment);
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
            boolean escalate = finding.category() != Category.NETWORK || dynamics.stream()
                    .anyMatch(d -> confirms(finding, d) && d.risk().compareTo(RiskLevel.LOW) > 0);
            risk = max(risk, escalate ? raise(finding.risk()) : finding.risk());
        }
        return risk;
    }

    private static boolean confirms(Finding staticFinding, Finding dynamicFinding) {
        if (ReportSections.evidence(dynamicFinding, "derived=") != null
                || ReportSections.evidence(staticFinding, "chain=") != null) {
            return false;
        }
        if (staticFinding.category() == dynamicFinding.category()) {
            String literal = ReportSections.evidence(staticFinding, "string=");
            if (staticFinding.category() == Category.FILE) {
                String event = ReportSections.evidence(dynamicFinding, "event=");
                if (literal != null) {
                    String path = ReportSections.evidence(dynamicFinding, "path=");
                    if (path == null || literal.isBlank() || !("FILE_READ".equals(event) || "FILE_READ_WRITE".equals(event))) {
                        return false;
                    }
                    String file = path.replace('\\', '/');
                    String expected = literal.replace('\\', '/');
                    return file.equals(expected) || file.endsWith("/" + expected);
                }
                String api = ReportSections.evidence(staticFinding, "api=");
                if (api != null && event != null) {
                    if (api.contains("RandomAccessFile") || api.endsWith(".copy") || api.endsWith(".newByteChannel")) {
                        return event.startsWith("FILE_");
                    }
                    boolean write = api.contains("Output") || api.contains("Writer") || api.contains(".write");
                    return (write ? "FILE_WRITE" : "FILE_READ").equals(event) || "FILE_READ_WRITE".equals(event);
                }
            }
            if (staticFinding.category() == Category.NETWORK) {
                if ("-1".equals(ReportSections.evidence(dynamicFinding, "port="))) {
                    return false;
                }
                // A socket event cannot confirm the URL, payload or protocol of a string or staged request.
                return literal == null && ReportSections.evidence(staticFinding, "api=") != null;
            }
            return true;
        }
        // A hidden class or a name assembled at runtime shows up as class loading or reflection.
        return staticFinding.category() == Category.OBFUSCATION
                && (dynamicFinding.category() == Category.CLASS_LOADING || dynamicFinding.category() == Category.REFLECTION);
    }

    private static List<String> reasons(List<MethodCorrelation> confirmed, List<Finding> staticOnly,
                                        List<Finding> dynamicOnly,
                                        ScanReport.UnverifiedMod unverified, ScanReport.Run run) {
        List<Reason> reasons = new ArrayList<>();
        for (MethodCorrelation correlation : confirmed) {
            Finding strongest = correlation.dynamicFindings().stream()
                    .max(Comparator.comparing(Finding::risk)).orElseThrow();
            reasons.add(new Reason(correlation.risk(), shortName(correlation.className()) + "."
                    + correlation.methodName() + Lang.t(": confirmed by the run - ", ": подтверждено запуском — ")
                    + strongest.description()));
        }
        Set<Assessment.Pattern> listed = new HashSet<>();
        for (Finding finding : staticOnly) {
            Assessment.Pattern pattern = Assessment.pattern(finding);
            if (pattern != null && !listed.add(pattern)) continue;
            reasons.add(new Reason(finding.risk(), where(finding) + finding.description()
                    + (run != null && run.executed() ? Lang.t(" (did not show up in the run)", " (при запуске не проявилось)") : ""), RiskScore.weight(finding)));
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
        reasons.stream()
                .filter(reason -> reason.risk().compareTo(RiskLevel.MEDIUM) >= 0)
                .sorted(Comparator.comparing(Reason::risk, BY_RISK_DESC).thenComparing(Comparator.comparingInt(Reason::priority).reversed()))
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
