package io.github.elarnn.jarprobe.cli;

import io.github.elarnn.jarprobe.cli.ScanReport.MethodCorrelation;
import io.github.elarnn.jarprobe.core.Finding;
import io.github.elarnn.jarprobe.core.RiskLevel;

import java.nio.file.Path;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.StringJoiner;

/** Report for human reading. */
final class TextReport {

    private static final String RULE = "=".repeat(72);

    private TextReport() {
    }

    static String render(ScanReport report) {
        StringBuilder out = new StringBuilder();
        Map<String, String> processes = ReportSections.processLabels(report);
        line(out, RULE);
        line(out, "JarProbe: " + Path.of(report.target().path()).getFileName());
        line(out, RULE);
        line(out, "Файл:    " + report.target().path());
        line(out, "SHA-256: " + report.target().sha256());
        line(out, "");
        line(out, "ВЕРДИКТ: " + report.verdict().title().toUpperCase(Locale.ROOT));
        for (String reason : report.reasons()) {
            line(out, "  - " + reason);
        }
        line(out, "");
        if (report.unverified() != null) {
            line(out, "ВНИМАНИЕ: " + ScanReport.UnverifiedMod.TITLE);
            line(out, "  " + report.unverified().reason());
            line(out, "  " + report.unverified().advice());
            line(out, "");
        }
        run(out, report.run());

        if (!report.metadata().isEmpty()) {
            section(out, "Сведения о моде");
            for (Finding finding : report.metadata()) {
                line(out, finding.description());
                for (String evidence : finding.evidence()) {
                    if (evidence.startsWith("entrypoint.") || evidence.startsWith("mixinConfig=")
                            || evidence.startsWith("nestedJar=")) {
                        line(out, "    " + evidence);
                    }
                }
            }
        }
        if (!report.confirmed().isEmpty()) {
            section(out, "Статика нашла, динамика подтвердила");
            for (MethodCorrelation correlation : report.confirmed()) {
                line(out, "[" + correlation.risk() + "] " + correlation.className() + "." + correlation.methodName());
                line(out, "  статика нашла:");
                findings(out, correlation.staticFindings(), processes);
                line(out, "  динамика подтвердила:");
                findings(out, correlation.dynamicFindings(), processes);
            }
        }
        standalone(out, "Только статика (при запуске не проявилось)", report.staticOnly(), processes);
        standalone(out, "Только динамика (не связано со статическими находками)", report.dynamicOnly(), processes);

        StringJoiner totals = new StringJoiner(", ", "Всего находок по исходному уровню риска: ", "");
        for (int i = RiskLevel.values().length - 1; i >= 0; i--) {
            RiskLevel level = RiskLevel.values()[i];
            totals.add(level + " " + report.totals().getOrDefault(level, 0L));
        }
        line(out, "");
        line(out, totals.toString());
        return out.toString();
    }

    private static void run(StringBuilder out, ScanReport.Run run) {
        if (!run.executed()) {
            line(out, "Запуск: не выполнялся — " + run.skippedReason());
            return;
        }
        String seconds = String.format(Locale.ROOT, "%.1f с", run.durationMillis() / 1000.0);
        line(out, run.timedOut()
                ? "Запуск: прерван по таймауту через " + seconds
                : "Запуск: завершился с кодом " + run.exitCode() + " за " + seconds);
        line(out, "Папка запуска: " + run.workDir());
        if (run.vmHidden()) {
            line(out, ScanReport.Run.VM_HIDDEN_TITLE + " — " + ScanReport.Run.VM_HIDDEN_NOTE);
        }
        line(out, "  вывод программы — output.log, находки агента — events.jsonl, дампы классов — cwd/jarprobe-dumps");
    }

    private static void standalone(StringBuilder out, String title, List<Finding> findings,
                                   Map<String, String> processes) {
        if (findings.isEmpty()) {
            return;
        }
        section(out, title);
        for (Finding finding : findings) {
            finding(out, finding, "", 1, processes);
            if (finding.methodName() != null) {
                line(out, "      метод: " + finding.className() + "." + finding.methodName());
            } else if (finding.className() != null) {
                line(out, "      класс: " + finding.className());
            }
        }
    }

    /** Findings of a method by descending risk; identical events (risk, description, dump) go on one line with (xN). */
    private static void findings(StringBuilder out, List<Finding> findings, Map<String, String> processes) {
        Map<String, Integer> repeats = new LinkedHashMap<>();
        Map<String, Finding> firstByKey = new LinkedHashMap<>();
        findings.stream()
                .sorted(Comparator.comparing(Finding::risk).reversed())
                .forEach(finding -> {
                    String key = finding.risk() + "|" + finding.description() + "|" + evidence(finding, "dump=")
                            + "|" + evidence(finding, "pid=");
                    repeats.merge(key, 1, Integer::sum);
                    firstByKey.putIfAbsent(key, finding);
                });
        firstByKey.forEach((key, finding) -> finding(out, finding, "    ", repeats.get(key), processes));
    }

    private static void finding(StringBuilder out, Finding finding, String indent, int repeats,
                                Map<String, String> processes) {
        String sourceLine = evidence(finding, "line=");
        line(out, indent + "[" + finding.risk() + "] " + finding.description()
                + (sourceLine != null ? " (строка " + sourceLine + ")" : "")
                + (repeats > 1 ? " (x" + repeats + ")" : "")
                + processSuffix(finding, processes));
        String dump = evidence(finding, "dump=");
        if (dump != null) {
            line(out, indent + "      дамп: " + dump);
        }
        // The file is shown when there is no class (a resource) or the class lies in a nested jar.
        String location = evidence(finding, "location=");
        if (location != null && (finding.className() == null || location.indexOf("!/") != location.lastIndexOf("!/"))) {
            line(out, indent + "      файл: " + location);
        }
    }

    /** « [дочерний процесс 1 (pid 20)]» for an event of a child or main JVM, if there are several processes. */
    private static String processSuffix(Finding finding, Map<String, String> processes) {
        String pid = evidence(finding, "pid=");
        return pid == null || !processes.containsKey(pid) ? "" : " [" + processes.get(pid) + "]";
    }

    private static String evidence(Finding finding, String prefix) {
        return finding.evidence().stream()
                .filter(e -> e.startsWith(prefix))
                .map(e -> e.substring(prefix.length()))
                .findFirst()
                .orElse(null);
    }

    private static void section(StringBuilder out, String title) {
        line(out, "");
        line(out, title);
        line(out, "-".repeat(title.length()));
    }

    private static void line(StringBuilder out, String text) {
        out.append(text).append(System.lineSeparator());
    }
}
