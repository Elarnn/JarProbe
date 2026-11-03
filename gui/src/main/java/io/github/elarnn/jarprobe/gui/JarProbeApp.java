package io.github.elarnn.jarprobe.gui;

import io.github.elarnn.jarprobe.cli.HtmlReport;
import io.github.elarnn.jarprobe.cli.JsonReport;
import io.github.elarnn.jarprobe.cli.ScanReport;
import javafx.animation.FadeTransition;
import javafx.animation.PauseTransition;
import javafx.animation.SequentialTransition;
import javafx.application.Application;
import javafx.geometry.Insets;
import javafx.geometry.Rectangle2D;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Screen;
import javafx.stage.Stage;
import javafx.util.Duration;

import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Objects;

/**
 * The JarProbe window. It only displays: scanning is Scan.run from cli, the HTML report is HtmlReport,
 * the same thing the command line calls.
 */
public final class JarProbeApp extends Application {

    private static final String STYLESHEET = "/io/github/elarnn/jarprobe/gui/jarprobe.css";

    private static final double PREFERRED_WIDTH = 1120;
    private static final double PREFERRED_HEIGHT = 840;
    private static final double MIN_WIDTH = 860;
    private static final double MIN_HEIGHT = 560;
    /** Room for the title bar and window borders, which are not part of the scene size. */
    private static final double SCREEN_MARGIN = 80;

    private final StackPane content = new StackPane();
    private final StackPane toastLayer = new StackPane();
    private final Button newScan = Ui.button("Новая проверка", Icon.REFRESH, false);
    private final Button export = Ui.button("Экспорт HTML", Icon.DOWNLOAD, true);
    private final Button exportJson = Ui.button("Экспорт JSON", Icon.DOWNLOAD, false);

    private Stage stage;
    private HomeView home;
    private ScanTask running;
    private Thread runningThread;
    private ScanReport report;
    private Path reportedJar;
    private File lastExportDirectory;

    @Override
    public void start(Stage primaryStage) {
        Fonts.load();
        stage = primaryStage;
        home = new HomeView(this::startScan);

        newScan.setOnAction(e -> showHome());
        export.setOnAction(e -> exportHtml());
        exportJson.setOnAction(e -> exportJson());
        for (Button button : new Button[] {newScan, exportJson, export}) {
            button.setVisible(false);
            button.managedProperty().bind(button.visibleProperty());
        }

        BorderPane root = new BorderPane();
        root.setTop(topBar());
        root.setCenter(new StackPane(content, toastLayer));
        toastLayer.setPickOnBounds(false);
        toastLayer.setMouseTransparent(true);

        Rectangle2D screen = Screen.getPrimary().getVisualBounds();
        Scene scene = new Scene(root, Math.min(PREFERRED_WIDTH, screen.getWidth() - SCREEN_MARGIN),
                Math.min(PREFERRED_HEIGHT, screen.getHeight() - SCREEN_MARGIN));
        scene.getStylesheets().add(Objects.requireNonNull(getClass().getResource(STYLESHEET),
                "нет таблицы стилей " + STYLESHEET).toExternalForm());
        stage.setTitle("JarProbe");
        stage.getIcons().addAll(Logo.image(32), Logo.image(64), Logo.image(256));
        stage.setMinWidth(Math.min(MIN_WIDTH, screen.getWidth()));
        stage.setMinHeight(Math.min(MIN_HEIGHT, screen.getHeight()));
        stage.setScene(scene);
        showHome();
        stage.show();
        fitToScreen(stage, screen);
    }

    /** The window with its title bar must lie within the visible area of the screen, not stick out below it. */
    static void fitToScreen(Stage window, Rectangle2D screen) {
        if (window.getHeight() > screen.getHeight()) {
            window.setHeight(screen.getHeight());
        }
        if (window.getWidth() > screen.getWidth()) {
            window.setWidth(screen.getWidth());
        }
        window.setX(screen.getMinX() + (screen.getWidth() - window.getWidth()) / 2);
        window.setY(screen.getMinY() + (screen.getHeight() - window.getHeight()) / 2);
    }

    /** Closing the window during a scan: we stop the launched jar rather than leaving it alive. */
    @Override
    public void stop() throws InterruptedException {
        if (running != null) {
            running.cancel(true);
            runningThread.join(10_000);
        }
    }

    private Node topBar() {
        Label name = Ui.label("JarProbe", "brand-name");
        Label tagline = Ui.label("сканер вредоносного кода в jar", "brand-tagline");
        VBox brand = new VBox(0, name, tagline);
        HBox bar = new HBox(14, Logo.create(38), brand, Ui.hSpacer(), newScan, exportJson, export);
        bar.getStyleClass().add("topbar");
        bar.setAlignment(Pos.CENTER_LEFT);
        return bar;
    }

    private void show(Node view, boolean reportScreen) {
        content.getChildren().setAll(view);
        newScan.setVisible(reportScreen);
        export.setVisible(reportScreen);
        exportJson.setVisible(reportScreen);
    }

    private void showHome() {
        report = null;
        show(home, false);
    }

    void startScan(Path jar) {
        ScanTask task = new ScanTask(jar, home.options());
        ProgressView progress = new ProgressView(jar, home.options(), () -> task.cancel(true));
        task.phaseProperty().addListener((obs, old, phase) -> progress.setPhase(phase));
        task.setOnSucceeded(e -> {
            progress.stop();
            finished();
            showReport(task.getValue(), jar);
        });
        task.setOnFailed(e -> {
            progress.stop();
            finished();
            showError(jar, task.getException());
        });
        task.setOnCancelled(e -> {
            progress.stop();
            finished();
            showHome();
        });

        running = task;
        runningThread = new Thread(task, "jarprobe-scan");
        runningThread.setDaemon(true);
        show(progress, false);
        runningThread.start();
    }

    private void finished() {
        running = null;
        runningThread = null;
    }

    private void showReport(ScanReport scanReport, Path jar) {
        report = scanReport;
        reportedJar = jar;
        show(new ReportView(scanReport, url -> getHostServices().showDocument(url)), true);
    }

    private void showError(Path jar, Throwable error) {
        String message = error.getMessage() == null || error.getMessage().isBlank()
                ? error.getClass().getSimpleName()
                : error.getMessage();
        Button back = Ui.button("Выбрать другой файл", Icon.FOLDER, true);
        back.setOnAction(e -> showHome());

        VBox card = new VBox(16,
                Ui.iconTile(Icon.SHIELD_X, 64, 32, "error-icon"),
                Ui.label("Не удалось проверить файл", "title-lg"),
                Ui.label(jar.getFileName().toString(), "file-name"),
                Ui.wrapped(message, "error-text"),
                back);
        card.getStyleClass().addAll("card", "error-card");
        card.setAlignment(Pos.CENTER);
        card.setMaxWidth(560);
        card.setMaxHeight(Region.USE_PREF_SIZE);
        show(new StackPane(card), false);
    }

    private void exportHtml() {
        export("Сохранить HTML-отчёт", "-report.html", "HTML-отчёт (*.html)", "*.html", HtmlReport::write);
    }

    private void exportJson() {
        export("Сохранить JSON-отчёт", "-report.json", "JSON-отчёт (*.json)", "*.json", JsonReport::write);
    }

    private interface ReportWriter {
        void write(ScanReport report, Path file) throws IOException;
    }

    private void export(String dialogTitle, String suffix, String filterName, String pattern, ReportWriter writer) {
        if (report == null) {
            return;
        }
        String base = reportedJar.getFileName().toString().replaceFirst("(?i)\\.jar$", "");
        FileChooser chooser = new FileChooser();
        chooser.setTitle(dialogTitle);
        chooser.setInitialFileName(base + suffix);
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter(filterName, pattern));
        if (lastExportDirectory != null && lastExportDirectory.isDirectory()) {
            chooser.setInitialDirectory(lastExportDirectory);
        }
        File file = chooser.showSaveDialog(stage);
        if (file == null) {
            return;
        }
        lastExportDirectory = file.getParentFile();
        try {
            writer.write(report, file.toPath());
            toast(Icon.CHECK_CIRCLE, "Отчёт сохранён: " + file.getAbsolutePath(), false);
        } catch (IOException e) {
            toast(Icon.ALERT, "Не удалось сохранить отчёт: " + e.getMessage(), true);
        }
    }

    /** A pop-up message at the bottom of the window: appears, stays a few seconds and fades. */
    private void toast(Icon icon, String text, boolean error) {
        Label label = Ui.label(text, "toast-text");
        label.setGraphic(icon.node(18));
        HBox toast = new HBox(label);
        toast.getStyleClass().addAll("toast", error ? "toast-error" : "toast-ok");
        toast.setMaxSize(Region.USE_PREF_SIZE, Region.USE_PREF_SIZE);
        StackPane.setAlignment(toast, Pos.BOTTOM_CENTER);
        StackPane.setMargin(toast, new Insets(0, 0, 28, 0));

        toastLayer.getChildren().setAll(toast);
        FadeTransition in = new FadeTransition(Duration.millis(180), toast);
        in.setFromValue(0);
        in.setToValue(1);
        FadeTransition out = new FadeTransition(Duration.millis(400), toast);
        out.setToValue(0);
        SequentialTransition sequence = new SequentialTransition(in, new PauseTransition(Duration.seconds(4)), out);
        sequence.setOnFinished(e -> toastLayer.getChildren().remove(toast));
        sequence.play();
    }
}
