package io.github.elarnn.jarprobe.cli;

import io.github.elarnn.jarprobe.cli.ScanReport.MethodCorrelation;
import io.github.elarnn.jarprobe.core.Category;
import io.github.elarnn.jarprobe.core.Finding;
import io.github.elarnn.jarprobe.core.RiskLevel;
import io.github.elarnn.jarprobe.core.Source;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
        List<Finding> metadata = new ArrayList<>();
        List<Finding> staticOnly = new ArrayList<>();
        Map<MethodKey, List<Finding>> staticByMethod = new LinkedHashMap<>();
        for (Finding finding : staticFindings) {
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
        for (Finding finding : dynamicFindings) {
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
        staticOnly.sort(Comparator.comparing(Finding::risk, BY_RISK_DESC));
        dynamicOnly.sort(Comparator.comparing(Finding::risk, BY_RISK_DESC));

        List<Finding> all = Stream.concat(staticFindings.stream(), dynamicFindings.stream()).toList();
        boolean stealer = looksLikeStealer(all);
        Verdict verdict = verdict(confirmed, staticOnly, dynamicOnly, stealer);
        if (unverified != null && verdict == Verdict.CLEAN) {
            verdict = Verdict.REVIEW;
        }
        return new ScanReport(target, verdict, reasons(confirmed, staticOnly, dynamicOnly, stealer, unverified), run,
                confirmed, staticOnly, dynamicOnly, metadata, totals(all), unverified);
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
                                        ScanReport.UnverifiedMod unverified) {
        List<Reason> reasons = new ArrayList<>();
        for (MethodCorrelation correlation : confirmed) {
            Finding strongest = correlation.dynamicFindings().stream()
                    .max(Comparator.comparing(Finding::risk)).orElseThrow();
            reasons.add(new Reason(correlation.risk(), shortName(correlation.className()) + "."
                    + correlation.methodName() + ": подтверждено запуском — " + strongest.description()));
        }
        for (Finding finding : staticOnly) {
            reasons.add(new Reason(finding.risk(), where(finding) + finding.description() + " (при запуске не проявилось)"));
        }
        for (Finding finding : dynamicOnly) {
            reasons.add(new Reason(finding.risk(), where(finding) + finding.description() + " (при запуске)"));
        }

        List<String> result = new ArrayList<>();
        if (unverified != null) {
            result.add(ScanReport.UnverifiedMod.TITLE + " — вердикт опирается только на статический анализ");
        }
        if (stealer) {
            result.add("Обращение к чувствительным данным и канал отправки в одном jar — типичная схема стилера");
        }
        reasons.stream()
                .filter(reason -> reason.risk().compareTo(RiskLevel.MEDIUM) >= 0)
                .sorted(Comparator.comparing(Reason::risk, BY_RISK_DESC))
                .limit(MAX_REASONS - result.size())
                .forEach(reason -> result.add("[" + reason.risk() + "] " + reason.text()));
        if (result.isEmpty()) {
            result.add("Находок уровня MEDIUM и выше нет");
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
