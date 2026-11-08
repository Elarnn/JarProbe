package io.github.elarnn.jarprobe.cli;

import io.github.elarnn.jarprobe.cli.ScanReport.MethodCorrelation;
import io.github.elarnn.jarprobe.core.Finding;
import io.github.elarnn.jarprobe.core.RiskLevel;

import java.nio.file.Path;
import java.util.Comparator;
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
            line(out, "ВНИМАНИЕ: " + report.unverified().title());
            line(out, "  " + report.unverified().reason());
            line(out, "  " + report.unverified().advice());
            line(out, "");
        }
        if (report.bloat() != null) {
            line(out, "ВНИМАНИЕ: " + report.bloat().heading());
            line(out, "  " + report.bloat().text());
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
        libraries(out, report.libraries());
        serverActivity(out, report.serverActivity());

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
        if (run.server() != null) {
            line(out, run.server().heading() + " — " + run.server().text());
        }
        if (run.sandbox() != null) {
            line(out, run.sandbox().heading() + " — " + run.sandbox().text());
        }
        if (!run.executed()) {
            line(out, "Запуск: не выполнялся — " + run.skippedReason());
            return;
        }
        String seconds = String.format(Locale.ROOT, "%.1f с", run.durationMillis() / 1000.0);
        line(out, "Запуск: " + outcome(run, seconds));
        line(out, "Папка запуска: " + run.workDir());
        if (run.vmHidden()) {
            line(out, ScanReport.Run.VM_HIDDEN_TITLE + " — " + ScanReport.Run.VM_HIDDEN_NOTE);
        }
        line(out, "  вывод программы — output.log, находки агента — "
                + (run.sandbox() != null ? "events/events.jsonl" : "events.jsonl") + ", дампы классов — "
                + (run.ranOnServer() ? "jarprobe-dumps" : "cwd/jarprobe-dumps"));
    }

    /** How the run ended, in lower case: "прерван по таймауту через 20.0 с". */
    static String outcome(ScanReport.Run run, String time) {
        if (run.timedOut()) {
            return "прерван по таймауту через " + time;
        }
        if (run.exitCode() == null) {
            // Only the server run ends this way: JarProbe itself stopped the server once it was ready.
            return "сервер остановлен после готовности через " + time;
        }
        return "завершился с кодом " + run.exitCode() + " за " + time;
    }

    private static void standalone(StringBuilder out, String title, List<Finding> findings,
                                   Map<String, String> processes) {
        if (findings.isEmpty()) {
            return;
        }
        section(out, title);
        for (ReportSections.Repeated repeated : ReportSections.collapse(findings)) {
            Finding finding = repeated.finding();
            finding(out, finding, "", repeated.count(), processes);
            if (finding.methodName() != null) {
                line(out, "      метод: " + finding.className() + "." + finding.methodName());
            } else if (finding.className() != null) {
                line(out, "      класс: " + finding.className());
            }
        }
    }

    /** Noise from library packages: one line per library, so the own code of the jar is visible. */
    private static void libraries(StringBuilder out, List<ScanReport.LibraryGroup> groups) {
        if (groups.isEmpty()) {
            return;
        }
        section(out, "Свёрнуто: находки в библиотечных пакетах");
        for (ScanReport.LibraryGroup group : groups) {
            line(out, group.library() + " — находок: " + group.count()
                    + ", максимальный риск: " + group.maxRisk());
            for (String example : group.examples()) {
                line(out, "      " + example);
            }
        }
    }

    /** What the server did by itself: a counter and a few kinds of events instead of thousands of lines. */
    private static void serverActivity(StringBuilder out, ScanReport.ServerActivity activity) {
        if (activity == null) {
            return;
        }
        section(out, ScanReport.ServerActivity.TITLE);
        line(out, activity.text());
        for (String example : activity.examples()) {
            line(out, "      " + example);
        }
    }

    /** Findings of a method by descending risk; identical events go on one line with (xN). */
    private static void findings(StringBuilder out, List<Finding> findings, Map<String, String> processes) {
        List<Finding> sorted = findings.stream().sorted(Comparator.comparing(Finding::risk).reversed()).toList();
        for (ReportSections.Repeated repeated : ReportSections.collapse(sorted)) {
            finding(out, repeated.finding(), "    ", repeated.count(), processes);
        }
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
