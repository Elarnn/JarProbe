package io.github.elarnn.jarprobe.gui;

import io.github.elarnn.jarprobe.cli.ReportSections;
import io.github.elarnn.jarprobe.cli.ScanReport;
import io.github.elarnn.jarprobe.cli.ScanReport.MethodCorrelation;
import io.github.elarnn.jarprobe.core.Finding;
import io.github.elarnn.jarprobe.core.Lang;
import io.github.elarnn.jarprobe.core.RiskLevel;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextField;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.RowConstraints;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.shape.Rectangle;

import java.nio.file.Path;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Report inside the window - the same sections as in the HTML report: verdict, links between static and dynamic findings,
 * timeline of dynamic events, static findings, mod information.
 */
final class ReportView extends ScrollPane {

    private static final double PAGE_WIDTH = 1040;

    private final VBox page = new VBox(26);

    ReportView(ScanReport report) {
        this(report, url -> {
        });
    }

    ReportView(ScanReport report, Consumer<String> openLink) {
        this(report, openLink, null);
    }

    /**
     * @param openLink        opens an address in the system browser: the official site of a loader
     * @param onInstallServer stage 17c: offers to install the missing server; null - there is nothing to offer
     */
    ReportView(ScanReport report, Consumer<String> openLink, Runnable onInstallServer) {
        getStyleClass().add("report");
        setFitToWidth(true);
        setHbarPolicy(ScrollBarPolicy.NEVER);

        List<Finding> timeline = ReportSections.timeline(report);
        List<Finding> statics = ReportSections.staticFindings(report);

        page.getStyleClass().add("page");
        page.setMaxWidth(PAGE_WIDTH);
        page.getChildren().add(hero(report));
        if (report.unverified() != null) {
            page.getChildren().add(unverifiedNotice(report.unverified()));
        }
        if (report.bloat() != null) {
            page.getChildren().add(notice(report.bloat().heading(), report.bloat().text()));
        }
        page.getChildren().addAll(stats(report, timeline.size(), statics.size()),
                runCard(report.run(), openLink, onInstallServer));
        if (!report.confirmed().isEmpty()) {
            page.getChildren().add(correlations(report.confirmed()));
        }
        page.getChildren().addAll(timeline(ReportSections.timelineByProcess(report), timeline.size(), report.run()),
                statics(statics));
        if (!report.libraries().isEmpty()) {
            page.getChildren().add(libraries(report.libraries()));
        }
        if (report.serverActivity() != null) {
            page.getChildren().add(serverActivity(report.serverActivity()));
        }
        if (!report.metadata().isEmpty()) {
            page.getChildren().add(metadata(report.metadata()));
        }

        StackPane wrapper = new StackPane(page);
        wrapper.setAlignment(Pos.TOP_CENTER);
        wrapper.getStyleClass().add("page-wrapper");
        setContent(wrapper);
    }

    /** Page content - for tests. */
    VBox page() {
        return page;
    }

    private static Node hero(ScanReport report) {
        ScanReport.Target target = report.target();
        Label file = Ui.label(Path.of(target.path()).getFileName().toString(), "hero-file");
        file.setGraphic(Icon.PACKAGE.node(16));
        VBox text = new VBox(4,
                Ui.label(Lang.t("VERDICT", "ВЕРДИКТ"), "caption"),
                Ui.label(report.verdict().title(), "hero-title"),
                file,
                Ui.wrapped(Format.fileSize(target.sizeBytes()) + "  ·  SHA-256 " + target.sha256(), "hero-meta", "mono"));
        text.setMinWidth(0);
        HBox.setHgrow(text, Priority.ALWAYS);
        if (!report.reasons().isEmpty()) {
            VBox reasons = new VBox(6);
            reasons.getStyleClass().add("reasons");
            for (String reason : report.reasons()) {
                Label line = Ui.wrapped(reason, "reason");
                line.setGraphic(Icon.CHEVRON_RIGHT.node(14));
                reasons.getChildren().add(line);
            }
            VBox.setMargin(reasons, new Insets(10, 0, 0, 0));
            text.getChildren().add(reasons);
        }

        HBox hero = new HBox(24, Ui.iconTile(Format.verdictIcon(report.verdict()), 80, 40, "hero-icon"), text);
        hero.getStyleClass().addAll("hero", Format.verdictClass(report.verdict()));
        return hero;
    }

    /** Warning under the verdict: running the mod via java -jar verified nothing. */
    private static Node unverifiedNotice(ScanReport.UnverifiedMod unverified) {
        return notice(unverified.title(), unverified.reason(), unverified.advice());
    }

    private static Node notice(String title, String... paragraphs) {
        VBox text = new VBox(6, Ui.wrapped(title, "option-title"));
        for (String paragraph : paragraphs) {
            text.getChildren().add(Ui.wrapped(paragraph, "note-text"));
        }
        text.setMinWidth(0);
        HBox.setHgrow(text, Priority.ALWAYS);
        HBox note = new HBox(12, Icon.ALERT.node(20), text);
        note.getStyleClass().add("note-warning");
        return note;
    }

    private static Node stats(ScanReport report, int dynamicCount, int staticCount) {
        return new HBox(14,
                stat(Icon.LINK, report.confirmed().size(), Lang.t("confirmed by the run", "подтверждено запуском")),
                stat(Icon.ACTIVITY, dynamicCount, Lang.t("run events", "динамических событий")),
                stat(Icon.SEARCH, staticCount, Lang.t("static findings", "статических находок")),
                riskTile(report.totals()));
    }

    private static Node stat(Icon icon, int value, String caption) {
        VBox tile = new VBox(10, Ui.iconTile(icon, 34, 18, "stat-icon"),
                Ui.label(String.valueOf(value), "stat-value"), Ui.wrapped(caption, "stat-label"));
        tile.getStyleClass().addAll("card", "stat");
        tile.setMinWidth(150);
        HBox.setHgrow(tile, Priority.ALWAYS);
        tile.setMaxWidth(Double.MAX_VALUE);
        return tile;
    }

    /** Bar of the distribution of findings by risk and labels with numbers. */
    private static Node riskTile(Map<RiskLevel, Long> totals) {
        RiskLevel[] levels = RiskLevel.values();
        long total = totals.values().stream().mapToLong(Long::longValue).sum();

        GridPane bar = new GridPane();
        bar.getStyleClass().add("risk-bar");
        bar.setHgap(2);
        RowConstraints row = new RowConstraints(14);
        bar.getRowConstraints().add(row);
        FlowPane legend = new FlowPane(14, 8);
        int column = 0;
        for (int i = levels.length - 1; i >= 0; i--) {
            RiskLevel level = levels[i];
            long count = totals.getOrDefault(level, 0L);
            if (count == 0) {
                continue;
            }
            ColumnConstraints constraints = new ColumnConstraints();
            constraints.setPercentWidth(100.0 * count / total);
            bar.getColumnConstraints().add(constraints);
            Region segment = new Region();
            segment.getStyleClass().addAll("risk-segment", Format.riskClass(level));
            segment.setMaxSize(Double.MAX_VALUE, Double.MAX_VALUE);
            bar.add(segment, column++, 0);

            Rectangle dot = new Rectangle(10, 10);
            dot.getStyleClass().addAll("dot", Format.riskClass(level));
            Label chip = Ui.label(Format.riskLabel(level) + "  " + count, "legend");
            chip.setGraphic(dot);
            legend.getChildren().add(chip);
        }

        VBox tile = new VBox(12, Ui.label(Lang.t("Findings by risk level", "Находки по уровню риска"), "stat-label"));
        if (total == 0) {
            tile.getChildren().add(Ui.label(Lang.t("No findings", "Находок нет"), "stat-value"));
        } else {
            tile.getChildren().addAll(bar, legend);
        }
        tile.getStyleClass().addAll("card", "stat", "risk-tile");
        tile.setMinWidth(260);
        tile.setPrefWidth(340);
        HBox.setHgrow(tile, Priority.ALWAYS);
        tile.setMaxWidth(Double.MAX_VALUE);
        return tile;
    }

    private static Node runCard(ScanReport.Run run, Consumer<String> openLink, Runnable onInstallServer) {
        Icon icon = !run.executed() ? Icon.INFO : run.timedOut() ? Icon.CLOCK : Icon.PLAY;
        VBox text = new VBox(6, Ui.label(Lang.t("Run", "Запуск"), "card-title"), Ui.wrapped(Format.runSummary(run), "run-summary"));
        text.setMinWidth(0);
        HBox.setHgrow(text, Priority.ALWAYS);
        if (run.server() != null) {
            // The server run is always visible: either the mod's code really ran here, or it did not run at all.
            Label server = Ui.wrapped(run.server().heading() + Lang.t(" - ", " — ") + run.server().text(), "option-warning");
            server.setGraphic(Icon.ALERT.node(16));
            text.getChildren().add(server);
            String site = run.server().officialSite();
            HBox actions = new HBox(10);
            if (site != null) {
                // A fixed address of the loader, never one from the jar: the user downloads the installer themselves.
                Button open = Ui.button(Lang.t("Open the loader site", "Открыть сайт загрузчика"), Icon.LINK, false);
                open.setOnAction(e -> openLink.accept(site));
                actions.getChildren().add(open);
            }
            if (onInstallServer != null) {
                // Stage 17c: JarProbe can install the server itself - the dialog asks first and shows what for.
                Button install = Ui.button(Lang.t("Install the server automatically", "Установить сервер автоматически"), Icon.DOWNLOAD, true);
                install.setOnAction(e -> onInstallServer.run());
                actions.getChildren().add(install);
            }
            if (!actions.getChildren().isEmpty()) {
                text.getChildren().add(actions);
            }
        }
        if (run.vmHidden()) {
            // Enabling the option is always visible in the report: the program observed a changed environment.
            Label hidden = Ui.wrapped(ScanReport.Run.vmHiddenTitle() + Lang.t(" - ", " — ") + ScanReport.Run.vmHiddenNote(),
                    "option-warning");
            hidden.setGraphic(Icon.ALERT.node(16));
            text.getChildren().add(hidden);
        }
        if (run.workDir() != null) {
            // A read-only field - the run folder path can be selected and copied.
            TextField path = new TextField(run.workDir());
            path.setEditable(false);
            path.setFocusTraversable(false);
            path.getStyleClass().add("path-field");
            text.getChildren().add(path);
        }
        HBox card = new HBox(16, Ui.iconTile(icon, 40, 20, "run-icon"), text);
        card.getStyleClass().addAll("card", "run-card");
        return card;
    }

    private static Node correlations(List<MethodCorrelation> correlations) {
        VBox section = section(Icon.LINK, Lang.t("Found by static analysis, confirmed by the run",
                        "Статика нашла — динамика подтвердила"), correlations.size(),
                Lang.t("A suspicious place in the code and real behavior in the run, in one and the same method.",
                        "Подозрительное место в коде и реальное поведение при запуске в одном и том же методе."));
        for (MethodCorrelation c : correlations) {
            Label method = Ui.wrapped(c.className() + "." + c.methodName(), "corr-method", "mono");
            HBox.setHgrow(method, Priority.ALWAYS);
            method.setMaxWidth(Double.MAX_VALUE);
            HBox head = new HBox(12, Ui.iconTile(Icon.CODE, 30, 16, "corr-icon"), method, FindingCard.riskBadge(c.risk()));
            head.setAlignment(Pos.CENTER_LEFT);

            GridPane columns = new GridPane();
            columns.setHgap(14);
            for (int i = 0; i < 2; i++) {
                ColumnConstraints half = new ColumnConstraints();
                half.setPercentWidth(50);
                columns.getColumnConstraints().add(half);
            }
            columns.add(column(Lang.t("STATIC ANALYSIS FOUND", "СТАТИКА НАШЛА"), Icon.SEARCH, "caption-static", c.staticFindings(), false), 0, 0);
            columns.add(column(Lang.t("THE RUN CONFIRMED", "ДИНАМИКА ПОДТВЕРДИЛА"), Icon.ACTIVITY, "caption-dynamic", c.dynamicFindings(), true), 1, 0);

            VBox card = new VBox(16, head, columns);
            card.getStyleClass().addAll("card", "corr");
            section.getChildren().add(card);
        }
        return section;
    }

    private static VBox column(String caption, Icon icon, String style, List<Finding> findings, boolean dynamic) {
        Label title = Ui.label(caption, "corr-caption", style);
        title.setGraphic(icon.node(14));
        VBox column = new VBox(8, title);
        Paged.fill(column, findings.size(), i -> FindingCard.create(findings.get(i), dynamic));
        return column;
    }

    private static Node timeline(List<ReportSections.ProcessGroup> groups, int count, ScanReport.Run run) {
        VBox section = section(Icon.CLOCK, Lang.t("Timeline of the run events", "Таймлайн динамических событий"),
                count, Lang.t("What the code did in the run - in order, with the place in the code and the call stack.",
                        "Что делал код при запуске — по порядку, с местом в коде и стеком вызовов."));
        if (count == 0) {
            section.getChildren().add(empty(run.executed()
                    ? Lang.t("The agent recorded no dangerous actions during the run.", "Во время запуска агент не зафиксировал опасных действий.")
                    : Lang.t("The jar was not run - ", "Jar не запускался — ") + run.skippedReason()));
            return section;
        }
        ZoneId zone = ZoneId.systemDefault();
        for (ReportSections.ProcessGroup group : groups) {
            if (group.label() != null) {
                section.getChildren().add(Ui.label(group.label(), "process-title"));
            }
            VBox items = new VBox();
            // Identical events become one card with a counter: a loop of a thousand calls is one fact.
            List<ReportSections.Repeated> events = ReportSections.collapse(group.events());
            Paged.fill(items, events.size(), i -> timelineItem(events.get(i), zone, i == events.size() - 1));
            section.getChildren().add(items);
        }
        return section;
    }

    private static Node timelineItem(ReportSections.Repeated repeated, ZoneId zone, boolean last) {
        Finding finding = repeated.finding();
        String time = ReportSections.evidence(finding, "time=");
        Label when = Ui.label(time == null ? "" : Format.time(time, zone), "tl-time", "mono");
        when.setMinWidth(112);
        when.setPrefWidth(112);
        when.setAlignment(Pos.TOP_RIGHT);

        Region line = new Region();
        line.getStyleClass().add("tl-line");
        line.setMaxHeight(last ? 18 : Double.MAX_VALUE);
        Rectangle dot = new Rectangle(14, 14);
        dot.getStyleClass().addAll("tl-dot", Format.riskClass(finding.risk()));
        StackPane rail = new StackPane(line, dot);
        rail.setMinWidth(22);
        rail.setPrefWidth(22);
        StackPane.setAlignment(line, Pos.TOP_CENTER);
        StackPane.setAlignment(dot, Pos.TOP_CENTER);
        StackPane.setMargin(dot, new Insets(16, 0, 0, 0));

        HBox card = FindingCard.create(finding, true, repeated.count());
        HBox.setHgrow(card, Priority.ALWAYS);
        // Padding on the card, not on the row: the timeline line runs without gaps.
        HBox.setMargin(card, new Insets(0, 0, 10, 0));
        return new HBox(10, when, rail, card);
    }

    private static Node statics(List<Finding> findings) {
        VBox section = section(Icon.SEARCH, Lang.t("Static findings", "Статические находки"), findings.size(),
                Lang.t("Suspicious places in the bytecode - the most dangerous first.",
                        "Подозрительные места в байткоде — от самых опасных."));
        if (findings.isEmpty()) {
            section.getChildren().add(empty(Lang.t("No static findings.", "Статических находок нет.")));
            return section;
        }
        // The order is the one the report was built with: by risk, and defineClass and exec first.
        Paged.fill(section, findings.size(), i -> FindingCard.create(findings.get(i), false));
        return section;
    }

    /** Collapsed noise from library packages: one card per library with a counter. */
    private static Node libraries(List<ScanReport.LibraryGroup> groups) {
        VBox section = section(Icon.PACKAGE, Lang.t("Folded: findings in library packages",
                        "Свёрнуто: находки в библиотечных пакетах"), groups.size(),
                Lang.t("The code of other libraries inside the jar. Findings of risk MEDIUM and lower are grouped so "
                        + "that they do not hide the code of the mod itself; this does not affect the verdict.",
                        "Код чужих библиотек внутри jar. Находки риска MEDIUM и ниже собраны в группы, "
                        + "чтобы не прятать за ними код самого мода; на вердикт это не влияет."));
        for (ScanReport.LibraryGroup group : groups) {
            HBox head = new HBox(10, FindingCard.riskBadge(group.maxRisk()),
                    Ui.label(group.library(), "card-title"), Ui.label(String.valueOf(group.count()), "count-pill"));
            head.setAlignment(Pos.CENTER_LEFT);
            VBox card = new VBox(8, head);
            for (String example : group.examples()) {
                card.getChildren().add(Ui.wrapped(example, "note-text"));
            }
            card.getStyleClass().addAll("card", "lib-card");
            section.getChildren().add(card);
        }
        return section;
    }

    /** What the server did by itself: one card with a counter, not thousands of findings. */
    private static Node serverActivity(ScanReport.ServerActivity activity) {
        VBox section = section(Icon.PACKAGE, ScanReport.ServerActivity.title(), 1, activity.text());
        HBox head = new HBox(10, FindingCard.riskBadge(activity.maxRisk()),
                Ui.label(Lang.t("The server and the loader", "Сервер и загрузчик"), "card-title"), Ui.label(String.valueOf(activity.events()), "count-pill"));
        head.setAlignment(Pos.CENTER_LEFT);
        VBox card = new VBox(8, head);
        for (String example : activity.examples()) {
            card.getChildren().add(Ui.wrapped(example, "note-text"));
        }
        card.getStyleClass().addAll("card", "lib-card");
        section.getChildren().add(card);
        return section;
    }

    private static Node metadata(List<Finding> metadata) {
        VBox section = section(Icon.TAG, Lang.t("About the mod", "Сведения о моде"), metadata.size(), null);
        for (Finding finding : metadata) {
            FlowPane chips = new FlowPane(8, 8);
            for (String evidence : finding.evidence()) {
                if (evidence.startsWith("location=")) {
                    continue;
                }
                int eq = evidence.indexOf('=');
                chips.getChildren().add(Ui.label(eq > 0
                        ? evidence.substring(0, eq) + ": " + evidence.substring(eq + 1)
                        : evidence, "chip"));
            }
            VBox card = new VBox(10, Ui.wrapped(finding.description(), "card-title"), chips);
            card.getStyleClass().addAll("card", "meta-card");
            section.getChildren().add(card);
        }
        return section;
    }

    private static VBox section(Icon icon, String title, int count, String hint) {
        Label name = Ui.label(title, "section-title");
        name.setGraphic(icon.node(20));
        HBox head = new HBox(10, name, Ui.label(String.valueOf(count), "count-pill"));
        head.setAlignment(Pos.CENTER_LEFT);
        VBox section = new VBox(12, head);
        if (hint != null) {
            VBox.setMargin(head, new Insets(0, 0, -6, 0));
            section.getChildren().add(Ui.wrapped(hint, "section-hint"));
        }
        section.getStyleClass().add("section");
        return section;
    }

    private static Node empty(String text) {
        Label label = Ui.wrapped(text, "empty-text");
        label.setGraphic(Icon.INFO.node(18));
        HBox box = new HBox(label);
        box.getStyleClass().addAll("card", "empty");
        return box;
    }
}
