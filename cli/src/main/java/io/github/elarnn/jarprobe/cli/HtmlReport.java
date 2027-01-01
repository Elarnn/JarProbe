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

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

/**
 * Self-contained HTML report (stage 9): a single file with embedded styles and no external resources,
 * so it can be forwarded. Collapsible call stacks use native &lt;details&gt;, no JS.
 * At the top the verdict, then links between static and dynamic findings, the timeline of dynamic events and the list of static findings.
 */
public final class HtmlReport {

    private HtmlReport() {
    }

    public static void write(ScanReport report, Path file) throws IOException {
        Path parent = file.toAbsolutePath().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Files.writeString(file, render(report), StandardCharsets.UTF_8);
    }

    static String render(ScanReport report) {
        String fileName = Path.of(report.target().path()).getFileName().toString();
        StringBuilder html = new StringBuilder(8192);
        html.append("<!DOCTYPE html>\n<html lang=\"" + Lang.current().code() + "\">\n<head>\n<meta charset=\"UTF-8\">\n")
                .append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">\n")
                .append("<title>JarProbe: ").append(escape(fileName)).append("</title>\n")
                .append("<style>\n").append(CSS).append("</style>\n</head>\n<body>\n");

        verdict(html, report, fileName);
        unverified(html, report.unverified());
        bloat(html, report.bloat());
        runInfo(html, report.run());
        for (var note : report.assessment().notes(report.run())) {
            html.append("<section><strong>").append(escape(note.heading()))
                    .append("</strong><p>").append(escape(note.body())).append("</p></section>\n");
        }
        correlations(html, report.confirmed());
        timeline(html, ReportSections.timelineByProcess(report));
        List<Finding> statics = ReportSections.staticFindings(report);
        List<Finding> visible = report.assessment().visible(statics);
        if (!visible.isEmpty() || statics.isEmpty()) staticFindings(html, visible);
        libraries(html, report.libraries());
        serverActivity(html, report.serverActivity(), report.run().client()!=null);
        metadata(html, report.metadata());
        totals(html, report);

        html.append("</body>\n</html>\n");
        return html.toString();
    }

    private static void verdict(StringBuilder html, ScanReport report, String fileName) {
        html.append("<header class=\"verdict ").append(report.verdict().name().toLowerCase(Locale.ROOT)).append("\">\n");
        html.append("<div class=\"vlabel\">").append(escape(report.verdict().title().toUpperCase(Locale.ROOT) + " · " + report.assessment().score().points() + "/100 · " + report.assessment().score().band()))
                .append("</div>\n");
        html.append("<h1>").append(escape(fileName)).append("</h1>\n");
        html.append("<div class=\"meta\">SHA-256: ").append(escape(report.target().sha256()))
                .append(" &middot; ").append(report.target().sizeBytes()).append(Lang.t(" bytes</div>\n", " байт</div>\n"));
        for (String line : report.identification().lines()) {
            html.append("<div class=\"identity\">").append(escape(line)).append("</div>\n");
        }
        if (!report.reasons().isEmpty()) {
            html.append("<ul class=\"reasons\">\n");
            for (String reason : report.reasons()) {
                html.append("<li>").append(escape(reason)).append("</li>\n");
            }
            html.append("</ul>\n");
        }
        html.append("</header>\n");
    }

    private static void unverified(StringBuilder html, ScanReport.UnverifiedMod unverified) {
        if (unverified == null) {
            return;
        }
        html.append("<section><div class=\"notice\"><strong>").append(escape(unverified.title()))
                .append("</strong><p>").append(escape(unverified.reason()))
                .append("</p><p>").append(escape(unverified.advice())).append("</p></div></section>\n");
    }

    /** The jar consists mostly of foreign library classes: a note next to the verdict. */
    private static void bloat(StringBuilder html, ScanReport.Bloat bloat) {
        if (bloat == null) {
            return;
        }
        html.append("<section><div class=\"notice\"><strong>").append(escape(bloat.heading()))
                .append("</strong><p>").append(escape(bloat.text())).append("</p></div></section>\n");
    }

    /** Collapsed noise: one line per library with a counter instead of hundreds of quiet findings. */
    private static void libraries(StringBuilder html, List<ScanReport.LibraryGroup> groups) {
        if (groups.isEmpty()) {
            return;
        }
        html.append("<section><h2>").append(escape(TextReport.librariesTitle())).append("</h2>\n")
                .append("<p class=\"hint\">").append(Lang.t("This is the code of other libraries inside the jar. "
                        + "Findings of risk MEDIUM and lower are grouped so that they do not hide the code of the mod "
                        + "itself; they affect the verdict the same as before.",
                        "Это код чужих библиотек внутри jar. Находки риска MEDIUM и ниже собраны в группы, чтобы не "
                        + "прятать за ними код самого мода; на вердикт они влияют так же, как раньше."))
                .append("</p>\n");
        for (ScanReport.LibraryGroup group : groups) {
            html.append("<div class=\"card lib\">\n<div class=\"card-head\">").append(riskBadge(group.maxRisk()))
                    .append(" <strong>").append(escape(group.library())).append("</strong> ")
                    .append("<span class=\"count\">").append(group.count()).append("</span></div>\n");
            html.append("<ul class=\"evidence\">\n");
            for (String example : group.examples()) {
                html.append("<li>").append(escape(example)).append("</li>\n");
            }
            html.append("</ul>\n</div>\n");
        }
        html.append("</section>\n");
    }

    /** What the server did by itself: one card with a counter. */
    private static void serverActivity(StringBuilder html, ScanReport.ServerActivity activity, boolean client) {
        if (activity == null) {
            return;
        }
        html.append("<section><h2>").append(escape(ScanReport.ServerActivity.title(client))).append("</h2>\n")
                .append("<p class=\"hint\">").append(escape(activity.text(client))).append("</p>\n")
                .append("<div class=\"card lib\">\n<div class=\"card-head\">").append(riskBadge(activity.maxRisk()))
                .append(" <strong>" + (client ? Lang.t("Client and loader","Клиент и загрузчик") : Lang.t("The server and the loader", "Сервер и загрузчик")) + "</strong> <span class=\"count\">").append(activity.events())
                .append("</span></div>\n<ul class=\"evidence\">\n");
        for (String example : activity.examples()) {
            html.append("<li>").append(escape(example)).append("</li>\n");
        }
        html.append("</ul>\n</div>\n</section>\n");
    }

    private static void runInfo(StringBuilder html, ScanReport.Run run) {
        html.append("<section class=\"run\"><h2>" + Lang.t("Run", "Запуск") + "</h2>\n<p>");
        if (run.server() != null) {
            html.append("<strong class=\"vm-hidden\">").append(escape(run.server().heading()))
                    .append("</strong> &mdash; ").append(escape(run.server().text(run.sandbox())));
            if (run.server().officialSite() != null) {
                // A fixed address of the loader, never one from the jar.
                html.append(" <a href=\"").append(escape(run.server().officialSite()))
                        .append("\" rel=\"noopener noreferrer\">" + Lang.t("Open the loader site", "Открыть сайт загрузчика") + "</a>");
            }
            html.append("<br>");
        }
        if (run.client() != null) html.append(escape(run.client().summary())).append("<br>");
        if (run.sandbox()) html.append(escape(run.sandboxNote())).append("<br>");
        if (!run.executed()) {
            html.append(Lang.t("Not performed - ", "Не выполнялся — ")).append(escape(run.skippedReason()));
        } else {
            String seconds = TextReport.seconds(run);
            String outcome = TextReport.outcome(run, seconds);
            html.append(Character.toUpperCase(outcome.charAt(0))).append(outcome.substring(1));
            if (run.vmHidden()) {
                html.append("<br><strong class=\"vm-hidden\">").append(escape(ScanReport.Run.vmHiddenTitle()))
                        .append("</strong> &mdash; ").append(escape(ScanReport.Run.vmHiddenNote()));
            }
            if (run.workDir() != null) {
                html.append("<br><span class=\"path\">" + Lang.t("Run folder: ", "Папка запуска: ")).append(escape(run.workDir())).append("</span>");
            }
        }
        html.append("</p></section>\n");
    }

    private static void correlations(StringBuilder html, List<MethodCorrelation> correlations) {
        if (correlations.isEmpty()) {
            return;
        }
        html.append("<section><h2>").append(Lang.t("Found by static analysis, confirmed by the run",
                        "Статика нашла, динамика подтвердила")).append("</h2>\n")
                .append("<p class=\"hint\">").append(Lang.t("Linked by class and method: a suspicious place in the "
                        + "code and real behavior in the run.", "Связь по классу и методу: подозрительное место в коде "
                        + "и реальное поведение при запуске.")).append("</p>\n");
        for (MethodCorrelation c : correlations) {
            html.append("<div class=\"corr\">\n");
            html.append("<div class=\"corr-head\">").append(riskBadge(c.risk())).append(' ')
                    .append("<code>").append(escape(c.className())).append('.').append(escape(c.methodName()))
                    .append("</code></div>\n");
            html.append("<div class=\"corr-cols\">\n");
            html.append("<div class=\"corr-col\"><div class=\"corr-title\">"
                    + Lang.t("static analysis found", "статика нашла") + "</div>\n");
            for (Finding f : c.staticFindings()) {
                findingCard(html, f, false);
            }
            html.append("</div>\n<div class=\"corr-col\"><div class=\"corr-title\">"
                    + Lang.t("the run confirmed", "динамика подтвердила") + "</div>\n");
            for (Finding f : c.dynamicFindings()) {
                findingCard(html, f, true);
            }
            html.append("</div>\n</div>\n</div>\n");
        }
        html.append("</section>\n");
    }

    private static void timeline(StringBuilder html, List<ReportSections.ProcessGroup> groups) {
        html.append("<section><h2>" + Lang.t("Timeline of the run events", "Таймлайн динамических событий") + "</h2>\n");
        if (groups.stream().allMatch(group -> group.events().isEmpty())) {
            html.append("<p class=\"hint\">" + Lang.t("No run events.", "Динамических событий нет.") + "</p>\n</section>\n");
            return;
        }
        for (ReportSections.ProcessGroup group : groups) {
            if (group.label() != null) {
                html.append("<h3 class=\"proc\">").append(escape(group.label())).append("</h3>\n");
            }
            html.append("<ol class=\"timeline\">\n");
            for (ReportSections.Repeated repeated : ReportSections.collapse(group.events())) {
                timelineItem(html, repeated.finding(), repeated.count());
            }
            html.append("</ol>\n");
        }
        html.append("</section>\n");
    }

    private static void timelineItem(StringBuilder html, Finding f, int count) {
        html.append("<li>\n");
        html.append("<div class=\"tl-head\">");
        String time = evidence(f, "time=");
        if (time != null) {
            html.append("<span class=\"time\">").append(escape(ReportSections.shortTime(time))).append("</span> ");
        }
        html.append(categoryBadge(f)).append(' ').append(triggerBadge(f)).append(' ')
                .append(riskBadge(f.risk()));
        if (count > 1) {
            html.append(" <span class=\"count\">&times;").append(count).append("</span>");
        }
        html.append("</div>\n");
        html.append("<div class=\"desc\">").append(escape(f.description())).append("</div>\n");
        if (f.className() != null) {
            html.append("<div class=\"where\"><code>").append(escape(f.className()));
            if (f.methodName() != null) {
                html.append('.').append(escape(f.methodName()));
            }
            html.append("</code></div>\n");
        }
        stackDetails(html, f);
        html.append("</li>\n");
    }

    private static void staticFindings(StringBuilder html, List<Finding> findings) {
        html.append("<section><h2>" + Lang.t("Static findings", "Статические находки") + "</h2>\n");
        if (findings.isEmpty()) {
            html.append("<p class=\"hint\">" + Lang.t("No static findings.", "Статических находок нет.") + "</p>\n</section>\n");
            return;
        }
        for (Finding f : findings) {
            findingCard(html, f, false);
        }
        html.append("</section>\n");
    }

    private static void metadata(StringBuilder html, List<Finding> metadata) {
        if (metadata.isEmpty()) {
            return;
        }
        html.append("<section><h2>" + Lang.t("About the mod", "Сведения о моде") + "</h2>\n");
        for (Finding f : metadata) {
            html.append("<div class=\"meta-item\"><div class=\"desc\">").append(escape(f.description())).append("</div>\n");
            html.append("<ul class=\"evidence\">\n");
            for (String e : f.evidence()) {
                if (!e.startsWith("location=")) {
                    html.append("<li>").append(escape(e)).append("</li>\n");
                }
            }
            html.append("</ul></div>\n");
        }
        html.append("</section>\n");
    }

    private static void totals(StringBuilder html, ScanReport report) {
        html.append("<footer>\n<div class=\"totals\">");
        RiskLevel[] levels = RiskLevel.values();
        for (int i = levels.length - 1; i >= 0; i--) {
            long count = report.totals().getOrDefault(levels[i], 0L);
            html.append("<span class=\"t ").append(levels[i].name().toLowerCase(Locale.ROOT)).append("\">")
                    .append(levels[i].name()).append(' ').append(count).append("</span>");
        }
        html.append("</div>\n<div class=\"gen\">" + Lang.t("JarProbe report", "Отчёт JarProbe") + "</div>\n</footer>\n");
    }

    private static void findingCard(StringBuilder html, Finding f, boolean dynamic) {
        html.append("<div class=\"card\">\n<div class=\"card-head\">")
                .append(riskBadge(f.risk())).append(' ').append(categoryBadge(f));
        if (dynamic) {
            html.append(' ').append(triggerBadge(f));
        }
        html.append("</div>\n<div class=\"desc\">").append(escape(f.description()));
        String line = evidence(f, "line=");
        if (line != null) {
            html.append(Lang.t(" <span class=\"muted\">(line ", " <span class=\"muted\">(строка ")).append(escape(line)).append(")</span>");
        }
        html.append("</div>\n");
        String dump = evidence(f, "dump=");
        if (dump != null) {
            html.append(Lang.t("<div class=\"path\">dump: ", "<div class=\"path\">дамп: ")).append(escape(dump)).append("</div>\n");
        }
        String location = evidence(f, "location=");
        if (location != null) {
            html.append(Lang.t("<div class=\"path\">file: ", "<div class=\"path\">файл: ")).append(escape(location)).append("</div>\n");
        }
        stackDetails(html, f);
        html.append("</div>\n");
    }

    /** Collapsible call stack (evidence frames "at ...") on a native details element. */
    private static void stackDetails(StringBuilder html, Finding f) {
        List<String> frames = ReportSections.stackFrames(f);
        if (frames.isEmpty()) {
            return;
        }
        html.append(Lang.t("<details class=\"stack\"><summary>call stack (", "<details class=\"stack\"><summary>стек вызовов (")).append(frames.size()).append(")</summary>\n<pre>");
        for (String frame : frames) {
            html.append(escape(frame)).append('\n');
        }
        html.append("</pre></details>\n");
    }

    private static String categoryBadge(Finding f) {
        return "<span class=\"badge cat\">" + escape(f.category().name()) + "</span>";
    }

    private static String riskBadge(RiskLevel risk) {
        return "<span class=\"badge risk " + risk.name().toLowerCase(Locale.ROOT) + "\">" + risk.name() + "</span>";
    }

    /** Forced-execution label (stage 8); natural behavior has no label. */
    private static String triggerBadge(Finding f) {
        String trigger = evidence(f, "trigger=");
        if (trigger == null) {
            return Lang.t("<span class=\"badge trig natural\">natural</span>", "<span class=\"badge trig natural\">обычный</span>");
        }
        return "<span class=\"badge trig forced\">" + Lang.t("forced: ", "вынужденный: ") + escape(trigger) + "</span>";
    }

    private static String evidence(Finding finding, String prefix) {
        return ReportSections.evidence(finding, prefix);
    }

    static String escape(String text) {
        if (text == null) {
            return "";
        }
        StringBuilder out = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '&' -> out.append("&amp;");
                case '<' -> out.append("&lt;");
                case '>' -> out.append("&gt;");
                case '"' -> out.append("&quot;");
                case '\'' -> out.append("&#39;");
                default -> out.append(c);
            }
        }
        return out.toString();
    }

    private static final String CSS = """
            :root{--bg:#f4f5f7;--card:#fff;--ink:#1c1e21;--muted:#6b7280;--line:#e2e5e9;}
            *{box-sizing:border-box;}
            body{margin:0;padding:0 0 48px;background:var(--bg);color:var(--ink);
              font:15px/1.5 system-ui,-apple-system,Segoe UI,Roboto,sans-serif;}
            h1{margin:.2em 0;font-size:1.6rem;word-break:break-all;}
            h2{font-size:1.1rem;margin:0 0 .6em;}
            section{max-width:960px;margin:20px auto;padding:0 20px;}
            code{font-family:ui-monospace,Consolas,Menlo,monospace;word-break:break-all;}
            .hint{color:var(--muted);margin:.2em 0 1em;}
            .muted{color:var(--muted);}
            .path{color:var(--muted);font-size:.85rem;word-break:break-all;margin:.2em 0;}
            .vm-hidden{color:#b45309;}
            header.verdict{color:#fff;padding:28px 20px;}
            header.verdict .identity{margin-top:6px;overflow-wrap:anywhere;}
            header.verdict .vlabel{font-weight:700;letter-spacing:.08em;font-size:.95rem;opacity:.95;}
            header.verdict .meta{opacity:.9;font-size:.85rem;word-break:break-all;}
            header.verdict .reasons{margin:.8em 0 0;padding-left:1.2em;}
            header.verdict.dangerous{background:#8e1b1b;}
            header.verdict.suspicious{background:#b45309;}
            header.verdict.review{background:#8a6d00;}
            header.verdict.clean{background:#1f7a3d;}
            .notice{background:#fff7d6;border:1px solid #e6c84f;border-left:4px solid #b45309;border-radius:6px;
              padding:10px 14px;}
            .notice p{margin:.4em 0 0;}
            .badge{display:inline-block;padding:1px 8px;border-radius:10px;font-size:.75rem;font-weight:600;
              white-space:nowrap;vertical-align:middle;}
            .badge.cat{background:#e5e7eb;color:#374151;}
            .badge.risk.critical{background:#7f1d1d;color:#fff;}
            .badge.risk.high{background:#dc2626;color:#fff;}
            .badge.risk.medium{background:#f59e0b;color:#1c1e21;}
            .badge.risk.low{background:#fde68a;color:#5b4700;}
            .badge.risk.info{background:#dbeafe;color:#1e40af;}
            .badge.trig.natural{background:#eef0f2;color:#6b7280;}
            .badge.trig.forced{background:#ede9fe;color:#5b21b6;}
            .count{display:inline-block;padding:1px 8px;border-radius:10px;font-size:.75rem;font-weight:700;
              background:#1f2937;color:#fff;vertical-align:middle;}
            .card.lib{border-left-color:#94a3b8;}
            .card{background:var(--card);border:1px solid var(--line);border-left:4px solid #cbd0d6;
              border-radius:6px;padding:10px 12px;margin:8px 0;}
            .card-head{margin-bottom:.3em;}
            .desc{margin:.1em 0;}
            .corr{background:var(--card);border:1px solid var(--line);border-radius:8px;margin:12px 0;overflow:hidden;}
            .corr-head{padding:10px 12px;background:#eef0f2;border-bottom:1px solid var(--line);}
            .corr-cols{display:flex;flex-wrap:wrap;}
            .corr-col{flex:1 1 320px;padding:10px 12px;}
            .corr-col:first-child{border-right:1px solid var(--line);}
            .corr-title{font-size:.8rem;text-transform:uppercase;letter-spacing:.05em;color:var(--muted);margin-bottom:.4em;}
            .proc{margin:18px 0 8px;font-size:15px;}
            .timeline{list-style:none;margin:0;padding:0;border-left:2px solid var(--line);}
            .timeline li{position:relative;margin:0 0 14px;padding:0 0 0 18px;}
            .timeline li::before{content:"";position:absolute;left:-7px;top:4px;width:10px;height:10px;
              border-radius:50%;background:#64748b;border:2px solid var(--bg);}
            .tl-head{margin-bottom:.2em;}
            .time{font-family:ui-monospace,Consolas,monospace;font-size:.8rem;color:var(--muted);}
            .where{font-size:.9rem;}
            details.stack{margin:.4em 0 0;}
            details.stack summary{cursor:pointer;color:var(--muted);font-size:.85rem;}
            details.stack pre{background:#0f172a;color:#e2e8f0;padding:10px;border-radius:6px;overflow:auto;
              font-size:.8rem;margin:.4em 0 0;}
            .meta-item{background:var(--card);border:1px solid var(--line);border-radius:6px;padding:10px 12px;margin:8px 0;}
            .evidence{margin:.3em 0 0;padding-left:1.2em;color:var(--muted);font-size:.85rem;}
            footer{max-width:960px;margin:24px auto 0;padding:0 20px;}
            .totals .t{display:inline-block;margin-right:8px;padding:2px 8px;border-radius:4px;font-size:.8rem;}
            .totals .t.critical{background:#7f1d1d;color:#fff;}
            .totals .t.high{background:#dc2626;color:#fff;}
            .totals .t.medium{background:#f59e0b;}
            .totals .t.low{background:#fde68a;}
            .totals .t.info{background:#dbeafe;}
            .gen{color:var(--muted);font-size:.8rem;margin-top:.6em;}
            """;
}
