/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.gui;

import io.github.elarnn.jarprobe.cli.ReportSections;
import io.github.elarnn.jarprobe.cli.ScanReport;
import io.github.elarnn.jarprobe.cli.ScanReport.MethodCorrelation;
import io.github.elarnn.jarprobe.core.Finding;
import io.github.elarnn.jarprobe.core.Lang;
import io.github.elarnn.jarprobe.core.RiskLevel;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ContentDisplay;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.IntFunction;
import java.util.function.Supplier;

/**
 * Report inside the window - the same sections as in the HTML report: verdict, links between static and dynamic findings,
 * timeline of dynamic events, static findings, mod information.
 * <p>
 * The page is a virtual list: every block and every card is a row, and a row is built only when it comes onto the
 * screen. When all the cards stayed in the scene, a window without a graphics card (a virtual machine draws in
 * software) went through every one of them on every frame of scrolling.
 */
final class ReportView extends StackPane {

    private static final double PAGE_WIDTH = 1040;
    private static final double SIDE = 32;
    /** Gaps above a row: under the top of the page, between the big blocks and inside a section. */
    private static final double TOP = 28;
    private static final double BLOCK = 26;
    private static final double IN_SECTION = 12;
    private static final double BOTTOM = 40;

    private final ObservableList<Row> rows = FXCollections.observableArrayList();
    private final ListView<Row> list = new ListView<>(rows);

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

        List<Finding> timeline = ReportSections.timeline(report);
        List<Finding> statics = ReportSections.staticFindings(report);

        List<Row> page = new ArrayList<>();
        page.add(new Row(TOP, () -> hero(report)));
        if (!report.run().executed() && (report.run().sandbox() || report.unverified() == null)) {
            page.add(new Row(BLOCK, () -> notice(
                    Lang.t("Dynamic analysis did not run", "Динамический анализ не выполнен"),
                    Format.runSummary(report.run()),
                    report.unverified() == null ? Lang.t("Static findings only.", "Доступен только статический анализ.")
                            : report.unverified().advice())));
        } else if (report.unverified() != null) {
            page.add(new Row(BLOCK, () -> unverifiedNotice(report.unverified())));
        }
        if (report.bloat() != null) {
            page.add(new Row(BLOCK, () -> notice(report.bloat().heading(), report.bloat().text())));
        }
        page.add(new Row(BLOCK, () -> stats(report, timeline.size(), statics.size())));
        page.add(new Row(BLOCK, () -> runCard(report.run(), openLink, onInstallServer)));
        for (var note : report.assessment().notes(report.run())) {
            page.add(new Row(BLOCK, () -> {
                VBox card = new VBox(6, Ui.wrapped(note.heading(), "option-title"), Ui.wrapped(note.body(), "note-text"));
                card.getStyleClass().add("card");
                return card;
            }));
        }
        if (!report.confirmed().isEmpty()) {
            correlations(page, report.confirmed());
        }
        timeline(page, ReportSections.timelineByProcess(report), timeline.size(), report.run());
        List<Finding> visible = report.assessment().visible(statics);
        if (!visible.isEmpty() || statics.isEmpty()) statics(page, visible);
        if (!report.libraries().isEmpty()) {
            libraries(page, report.libraries());
        }
        if (report.serverActivity() != null) {
            serverActivity(page, report.serverActivity(), report.run().client()!=null);
        }
        if (!report.metadata().isEmpty()) {
            metadata(page, report.metadata());
        }
        page.add(new Row(BOTTOM, Region::new));
        rows.setAll(page);

        list.getStyleClass().add("report-list");
        list.setFocusTraversable(false);
        list.setCellFactory(view -> new RowCell());
        getChildren().add(list);
    }

    /** The list on the screen - for tests: which rows are built, scrolling to a row. */
    ListView<Row> list() {
        return list;
    }

    /**
     * The whole page at once, built anew outside the list - for tests and the full screenshot. The window never
     * builds it.
     */
    VBox page() {
        VBox page = new VBox();
        page.getStyleClass().add("page");
        page.setMaxWidth(PAGE_WIDTH);
        for (Row row : rows) {
            Node node = row.build();
            VBox.setMargin(node, new Insets(row.gap(), 0, 0, 0));
            page.getChildren().add(node);
        }
        return page;
    }

    private static Node hero(ScanReport report) {
        ScanReport.Target target = report.target();
        Label file = Ui.label(Path.of(target.path()).getFileName().toString(), "hero-file");
        file.setGraphic(Icon.PACKAGE.node(16));
        VBox text = new VBox(4,
                Ui.label(Lang.t("VERDICT", "ВЕРДИКТ") + " · " + report.assessment().score().points() + "/100 · " + report.assessment().score().band(), "caption"),
                Ui.label(report.verdict().title(), "hero-title"),
                file,
                Ui.wrapped(Format.fileSize(target.sizeBytes()) + "  ·  SHA-256 " + target.sha256(), "hero-meta", "mono"));
        for (String line : report.identification().lines()) {
            text.getChildren().add(Ui.wrapped(line,"hero-meta"));
        }
        report.metadata().stream().filter(f -> f.evidence().stream().anyMatch(x -> x.startsWith("modrinth=")))
                .findFirst().ifPresent(f -> text.getChildren().add(Ui.wrapped(f.description(),"hero-meta")));
        text.setMinWidth(0);
        HBox.setHgrow(text, Priority.ALWAYS);
        if (!report.reasons().isEmpty()) {
            VBox reasons = new VBox(6);
            reasons.getStyleClass().add("reasons");
            for (String reason : report.reasons()) {
                if (report.identification().exactFamily()!=null && reason.contains("SHA-256")) continue;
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
        if (run.sandbox()) text.getChildren().add(Ui.wrapped(run.sandboxNote(), "option-hint"));
        if (run.client() != null) {
            var client = run.client();
            text.getChildren().add(Ui.wrapped("Minecraft " + client.minecraft() + " · Fabric " + client.loaderVersion()
                    + Lang.t(" · background client", " · фоновый клиент"), "option-title"));
            text.getChildren().add(Ui.wrapped(client.ready()
                    ? Lang.t("Texture atlas built. No world was entered.", "Атлас текстур создан. Вход в мир не выполнялся.")
                    : Lang.t("Client initialization not confirmed.", "Инициализация клиента не подтверждена."), "note-text"));
        }
        if (run.server() != null) {
            // The server run is always visible: either the mod's code really ran here, or it did not run at all.
            Label server = Ui.wrapped(run.server().heading() + Lang.t(" - ", " — ") + run.server().text(run.sandbox()), "option-warning");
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

    private static void correlations(List<Row> page, List<MethodCorrelation> correlations) {
        section(page, Icon.LINK, Lang.t("Found by static analysis, confirmed by the run",
                        "Статика нашла — динамика подтвердила"), correlations.size(),
                Lang.t("A suspicious place in the code and real behavior in the run, in one and the same method.",
                        "Подозрительное место в коде и реальное поведение при запуске в одном и том же методе."));
        for (MethodCorrelation c : correlations) {
            page.add(new Row(IN_SECTION, () -> correlation(c)));
        }
    }

    private static Node correlation(MethodCorrelation c) {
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
        return card;
    }

    private static VBox column(String caption, Icon icon, String style, List<Finding> findings, boolean dynamic) {
        Label title = Ui.label(caption, "corr-caption", style);
        title.setGraphic(icon.node(14));
        VBox column = new VBox(8, title);
        Paged.fill(column, findings.size(), i -> FindingCard.create(findings.get(i), dynamic));
        return column;
    }

    private void timeline(List<Row> page, List<ReportSections.ProcessGroup> groups, int count, ScanReport.Run run) {
        section(page, Icon.CLOCK, Lang.t("Timeline of the run events", "Таймлайн динамических событий"),
                count, Lang.t("What the code did in the run - in order, with the place in the code and the call stack.",
                        "Что делал код при запуске — по порядку, с местом в коде и стеком вызовов."));
        if (count == 0) {
            String text = run.executed()
                    ? Lang.t("The agent recorded no dangerous actions during the run.", "Во время запуска агент не зафиксировал опасных действий.")
                    : Lang.t("The jar was not run - ", "Jar не запускался — ") + run.skippedReason();
            page.add(new Row(IN_SECTION, () -> empty(text)));
            return;
        }
        ZoneId zone = ZoneId.systemDefault();
        for (ReportSections.ProcessGroup group : groups) {
            if (group.label() != null) {
                page.add(new Row(IN_SECTION, () -> Ui.label(group.label(), "process-title")));
            }
            // Identical events become one card with a counter: a loop of a thousand calls is one fact.
            List<ReportSections.Repeated> events = ReportSections.collapse(group.events());
            // The items touch each other: the line of the timeline runs through them without gaps.
            paged(page, events.size(), i -> new Row(i == 0 ? IN_SECTION : 0,
                    () -> timelineItem(events.get(i), zone, i == events.size() - 1)));
        }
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

    private void statics(List<Row> page, List<Finding> findings) {
        section(page, Icon.SEARCH, Lang.t("Static findings", "Статические находки"), findings.size(),
                Lang.t("Suspicious places in the bytecode - the most dangerous first.",
                        "Подозрительные места в байткоде — от самых опасных."));
        if (findings.isEmpty()) {
            page.add(new Row(IN_SECTION, () -> empty(Lang.t("No static findings.", "Статических находок нет."))));
            return;
        }
        // The order is the one the report was built with: by risk, and defineClass and exec first.
        paged(page, findings.size(), i -> new Row(IN_SECTION, () -> FindingCard.create(findings.get(i), false)));
    }

    /**
     * A long list goes into the page in portions with a row of "show more" buttons: the rows are cheap now, but a
     * timeline of thousands of events would push the static findings far out of reach.
     */
    private void paged(List<Row> page, int total, IntFunction<Row> item) {
        page.addAll(portion(total, 0, Paged.PAGE, item));
    }

    private List<Row> portion(int total, int from, int count, IntFunction<Row> item) {
        List<Row> out = new ArrayList<>();
        int to = Math.min(total, from + count);
        for (int i = from; i < to; i++) {
            out.add(item.apply(i));
        }
        if (to < total) {
            Row[] more = new Row[1];
            more[0] = new Row(IN_SECTION, () -> Paged.buttons(total - to, next -> {
                int at = rows.indexOf(more[0]);
                if (at >= 0) {
                    rows.remove(at);
                    rows.addAll(at, portion(total, to, next, item));
                }
            }));
            out.add(more[0]);
        }
        return out;
    }

    /** Collapsed noise from library packages: one card per library with a counter. */
    private static void libraries(List<Row> page, List<ScanReport.LibraryGroup> groups) {
        section(page, Icon.PACKAGE, Lang.t("Folded: findings in library packages",
                        "Свёрнуто: находки в библиотечных пакетах"), groups.size(),
                Lang.t("The code of other libraries inside the jar. Findings of risk MEDIUM and lower are grouped so "
                                + "that they do not hide the code of the mod itself; this does not affect the verdict.",
                        "Код чужих библиотек внутри jar. Находки риска MEDIUM и ниже собраны в группы, "
                                + "чтобы не прятать за ними код самого мода; на вердикт это не влияет."));
        for (ScanReport.LibraryGroup group : groups) {
            page.add(new Row(IN_SECTION, () -> library(group)));
        }
    }

    private static Node library(ScanReport.LibraryGroup group) {
        HBox head = new HBox(10, FindingCard.riskBadge(group.maxRisk()),
                Ui.label(group.library(), "card-title"), Ui.label(String.valueOf(group.count()), "count-pill"));
        head.setAlignment(Pos.CENTER_LEFT);
        VBox card = new VBox(8, head);
        for (String example : group.examples()) {
            card.getChildren().add(Ui.wrapped(example, "note-text"));
        }
        card.getStyleClass().addAll("card", "lib-card");
        return card;
    }

    /** What the server did by itself: one card with a counter, not thousands of findings. */
    private static void serverActivity(List<Row> page, ScanReport.ServerActivity activity, boolean client) {
        section(page, Icon.PACKAGE, ScanReport.ServerActivity.title(client), 1, activity.text(client));
        page.add(new Row(IN_SECTION, () -> serverCard(activity,client)));
    }

    private static Node serverCard(ScanReport.ServerActivity activity, boolean client) {
        HBox head = new HBox(10, FindingCard.riskBadge(activity.maxRisk()),
                Ui.label((client ? Lang.t("Client and loader","Клиент и загрузчик") : Lang.t("The server and the loader", "Сервер и загрузчик")), "card-title"), Ui.label(String.valueOf(activity.events()), "count-pill"));
        head.setAlignment(Pos.CENTER_LEFT);
        VBox card = new VBox(8, head);
        for (String example : activity.examples()) {
            card.getChildren().add(Ui.wrapped(example, "note-text"));
        }
        card.getStyleClass().addAll("card", "lib-card");
        return card;
    }

    private static void metadata(List<Row> page, List<Finding> metadata) {
        section(page, Icon.TAG, Lang.t("About the mod", "Сведения о моде"), metadata.size(), null);
        for (Finding finding : metadata) {
            page.add(new Row(IN_SECTION, () -> metaCard(finding)));
        }
    }

    private static Node metaCard(Finding finding) {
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
        return card;
    }

    /** The head of a section and its hint; the cards follow as rows of their own. */
    private static void section(List<Row> page, Icon icon, String title, int count, String hint) {
        page.add(new Row(BLOCK, () -> {
            Label name = Ui.label(title, "section-title");
            name.setGraphic(icon.node(20));
            HBox head = new HBox(10, name, Ui.label(String.valueOf(count), "count-pill"));
            head.setAlignment(Pos.CENTER_LEFT);
            return head;
        }));
        if (hint != null) {
            page.add(new Row(IN_SECTION - 6, () -> Ui.wrapped(hint, "section-hint")));
        }
    }

    private static Node empty(String text) {
        Label label = Ui.wrapped(text, "empty-text");
        label.setGraphic(Icon.INFO.node(18));
        HBox box = new HBox(label);
        box.getStyleClass().addAll("card", "empty");
        return box;
    }

    /**
     * A row of the page: the gap above it and how to build it. The built node is kept, so that a stack the user
     * opened is still open after scrolling away and back.
     */
    static final class Row {

        private final double gap;
        private final Supplier<Node> factory;
        private Node node;

        Row(double gap, Supplier<Node> factory) {
            this.gap = gap;
            this.factory = factory;
        }

        double gap() {
            return gap;
        }

        Node node() {
            if (node == null) {
                node = factory.get();
            }
            return node;
        }

        /** A fresh node that is not kept - for {@link #page()}. */
        Node build() {
            return factory.get();
        }
    }

    /**
     * A cell puts a row into a column of the page width in the middle of the window. Its height is the one the row
     * asks for at this width, so wrapped text gets all the lines it needs.
     */
    private static final class RowCell extends ListCell<Row> {

        private final StackPane column = new StackPane();
        private final StackPane box = new StackPane(column);

        RowCell() {
            getStyleClass().add("report-row");
            setContentDisplay(ContentDisplay.GRAPHIC_ONLY);
            column.setAlignment(Pos.TOP_LEFT);
            column.setMaxWidth(PAGE_WIDTH - 2 * SIDE);
            box.setAlignment(Pos.TOP_CENTER);
        }

        @Override
        protected void updateItem(Row row, boolean empty) {
            super.updateItem(row, empty);
            if (empty || row == null) {
                column.getChildren().clear();
                setGraphic(null);
                return;
            }
            box.setPadding(new Insets(row.gap(), SIDE, 0, SIDE));
            column.getChildren().setAll(row.node());
            setGraphic(box);
        }

        @Override
        protected double computePrefHeight(double width) {
            return getGraphic() == null ? 0 : box.prefHeight(width > 0 ? width : getWidth());
        }

        @Override
        protected double computeMinHeight(double width) {
            return 0;
        }

        /** Otherwise the list measures wrapped text as one line and grows a horizontal scroll bar. */
        @Override
        protected double computePrefWidth(double height) {
            return 0;
        }
    }
}
