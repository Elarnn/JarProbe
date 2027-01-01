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
        line(out, Lang.t("File:    ", "Файл:    ") + report.target().path());
        line(out, "SHA-256: " + report.target().sha256());
        line(out, "");
        line(out, Lang.t("VERDICT: ", "ВЕРДИКТ: ") + report.verdict().title().toUpperCase(Locale.ROOT) + " · " + report.assessment().score().points() + "/100 · " + report.assessment().score().band());
        for (String summary : report.identification().lines()) line(out, summary);
        for (String reason : report.reasons()) {
            line(out, "  - " + reason);
        }
        line(out, "");
        if (report.unverified() != null) {
            line(out, Lang.t("WARNING: ", "ВНИМАНИЕ: ") + report.unverified().title());
            line(out, "  " + report.unverified().reason());
            line(out, "  " + report.unverified().advice());
            line(out, "");
        }
        if (report.bloat() != null) {
            line(out, Lang.t("WARNING: ", "ВНИМАНИЕ: ") + report.bloat().heading());
            line(out, "  " + report.bloat().text());
            line(out, "");
        }
        run(out, report.run());
        for (var note : report.assessment().notes(report.run())) {
            line(out, note.heading());
            line(out, "  " + note.body());
        }

        if (!report.metadata().isEmpty()) {
            section(out, Lang.t("About the mod", "Сведения о моде"));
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
            section(out, Lang.t("Found by static analysis, confirmed by the run", "Статика нашла, динамика подтвердила"));
            for (MethodCorrelation correlation : report.confirmed()) {
                line(out, "[" + correlation.risk() + "] " + correlation.className() + "." + correlation.methodName());
                line(out, Lang.t("  static analysis found:", "  статика нашла:"));
                findings(out, correlation.staticFindings(), processes);
                line(out, Lang.t("  the run confirmed:", "  динамика подтвердила:"));
                findings(out, correlation.dynamicFindings(), processes);
            }
        }
        standalone(out, Lang.t("Static analysis only (did not show up in the run)", "Только статика (при запуске не проявилось)"), report.assessment().visible(report.staticOnly()), processes);
        standalone(out, Lang.t("Run only (not linked to static findings)", "Только динамика (не связано со статическими находками)"), report.dynamicOnly(), processes);
        libraries(out, report.libraries());
        serverActivity(out, report.serverActivity(), report.run().client()!=null);

        StringJoiner totals = new StringJoiner(", ", Lang.t("All findings by original risk level: ", "Всего находок по исходному уровню риска: "), "");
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
            line(out, run.server().heading() + " — " + run.server().text(run.sandbox()));
        }
        if (run.client() != null) line(out, run.client().summary());
        if (run.sandbox()) line(out, run.sandboxNote());
        if (!run.executed()) {
            line(out, Lang.t("Run: not performed - ", "Запуск: не выполнялся — ") + run.skippedReason());
            return;
        }
        String seconds = seconds(run);
        line(out, Lang.t("Run: ", "Запуск: ") + outcome(run, seconds));
        if (run.workDir() != null) line(out, Lang.t("Run folder: ", "Папка запуска: ") + run.workDir());
        if (run.vmHidden()) {
            line(out, ScanReport.Run.vmHiddenTitle() + " — " + ScanReport.Run.vmHiddenNote());
        }
        line(out, Lang.t("  program output - output.log, agent findings - events.jsonl, class dumps - ",
                "  вывод программы — output.log, находки агента — events.jsonl, дампы классов — ")
                + (run.ranOnServer() || run.client() != null ? "jarprobe-dumps" : "cwd/jarprobe-dumps"));
    }

    /** The heading of the folded findings of library packages: the text, HTML and the window say the same. */
    static String librariesTitle() {
        return Lang.t("Folded: findings in library packages", "Свёрнуто: находки в библиотечных пакетах");
    }

    /** The duration of the run: "20.0 s". */
    static String seconds(ScanReport.Run run) {
        return String.format(Locale.ROOT, "%.1f", run.durationMillis() / 1000.0) + Lang.t(" s", " с");
    }

    /** How the run ended, in lower case: "stopped by the timeout after 20.0 s". */
    static String outcome(ScanReport.Run run, String time) {
        if (run.timedOut()) {
            return Lang.t("stopped by the timeout after ", "прерван по таймауту через ") + time;
        }
        if (run.client() != null && run.client().ready())
            return Lang.t("client stopped after startup · ", "клиент остановлен после запуска · ") + time;
        if (run.exitCode() == null) {
            // Only the server run ends this way: JarProbe itself stopped the server once it was ready.
            return Lang.t("the server was stopped after getting ready, after ",
                    "сервер остановлен после готовности через ") + time;
        }
        return Lang.t("exited with code " + run.exitCode() + " after ",
                "завершился с кодом " + run.exitCode() + " за ") + time;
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
                line(out, Lang.t("      method: ", "      метод: ") + finding.className() + "." + finding.methodName());
            } else if (finding.className() != null) {
                line(out, Lang.t("      class: ", "      класс: ") + finding.className());
            }
        }
    }

    /** Noise from library packages: one line per library, so the own code of the jar is visible. */
    private static void libraries(StringBuilder out, List<ScanReport.LibraryGroup> groups) {
        if (groups.isEmpty()) {
            return;
        }
        section(out, librariesTitle());
        for (ScanReport.LibraryGroup group : groups) {
            line(out, group.library() + Lang.t(" - findings: ", " — находок: ") + group.count()
                    + Lang.t(", highest risk: ", ", максимальный риск: ") + group.maxRisk());
            for (String example : group.examples()) {
                line(out, "      " + example);
            }
        }
    }

    /** What the server did by itself: a counter and a few kinds of events instead of thousands of lines. */
    private static void serverActivity(StringBuilder out, ScanReport.ServerActivity activity, boolean client) {
        if (activity == null) {
            return;
        }
        section(out, ScanReport.ServerActivity.title(client));
        line(out, activity.text(client));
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
                + (sourceLine != null ? Lang.t(" (line ", " (строка ") + sourceLine + ")" : "")
                + (repeats > 1 ? " (x" + repeats + ")" : "")
                + processSuffix(finding, processes));
        String dump = evidence(finding, "dump=");
        if (dump != null) {
            line(out, indent + Lang.t("      dump: ", "      дамп: ") + dump);
        }
        // The file is shown when there is no class (a resource) or the class lies in a nested jar.
        String location = evidence(finding, "location=");
        if (location != null && (finding.className() == null || location.indexOf("!/") != location.lastIndexOf("!/"))) {
            line(out, indent + Lang.t("      file: ", "      файл: ") + location);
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
