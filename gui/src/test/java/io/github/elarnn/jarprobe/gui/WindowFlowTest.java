package io.github.elarnn.jarprobe.gui;

import io.github.elarnn.jarprobe.cli.Scan;
import io.github.elarnn.jarprobe.cli.loader.LoaderType;
import io.github.elarnn.jarprobe.cli.loader.TemplateLibrary;
import io.github.elarnn.jarprobe.cli.loader.Version;
import io.github.elarnn.jarprobe.cli.loader.install.InstallPlan;
import io.github.elarnn.jarprobe.cli.ScanReport;
import io.github.elarnn.jarprobe.cli.Verdict;
import io.github.elarnn.jarprobe.core.Category;
import io.github.elarnn.jarprobe.core.Finding;
import io.github.elarnn.jarprobe.core.RiskLevel;
import io.github.elarnn.jarprobe.core.Source;
import javafx.application.Platform;
import javafx.geometry.Orientation;
import javafx.geometry.Rectangle2D;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.SnapshotParameters;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.Labeled;
import javafx.scene.control.ScrollBar;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleButton;
import javafx.scene.image.PixelReader;
import javafx.scene.image.WritableImage;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.paint.Color;
import javafx.stage.Screen;
import javafx.stage.Stage;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The real JarProbe window: scanning a sample through the same path as the user, and screen shots
 * in build/screenshots. JavaFX does not start without a display - the test is skipped.
 */
class WindowFlowTest {

    private static final Path SAMPLES_DIR = Path.of(System.getProperty("jarprobe.samplesDir"));
    private static final Path SHOTS = Path.of(System.getProperty("jarprobe.screenshotsDir"));

    private static Stage stage;
    private static JarProbeApp app;

    @BeforeAll
    static void startToolkit() throws Exception {
        FxToolkit.start();
        app = new JarProbeApp();
        fx(() -> {
            stage = new Stage();
            app.start(stage);
            return null;
        });
        Files.createDirectories(SHOTS);
    }

    @AfterAll
    static void closeWindow() throws Exception {
        if (stage != null) {
            fx(() -> {
                stage.close();
                return null;
            });
        }
    }

    @Test
    void windowFitsTheScreen() throws Exception {
        Rectangle2D screen = Screen.getPrimary().getVisualBounds();
        assertTrue(fx(() -> stage.getHeight()) <= screen.getHeight(),
                "окно выше экрана: " + fx(() -> stage.getHeight()) + " > " + screen.getHeight());
        assertTrue(fx(() -> stage.getWidth()) <= screen.getWidth());
        assertTrue(fx(() -> stage.getY()) >= screen.getMinY(), "верх окна за пределами экрана");
        assertTrue(fx(() -> stage.getY() + stage.getHeight()) <= screen.getMaxY() + 1, "низ окна за пределами экрана");
    }

    @Test
    void fitToScreenShrinksAWindowTallerThanTheScreen() throws Exception {
        Rectangle2D small = new Rectangle2D(0, 0, 1000, 600);
        fx(() -> {
            Stage tall = new Stage();
            tall.setScene(new Scene(new StackPane(), 1400, 900));
            tall.show();
            JarProbeApp.fitToScreen(tall, small);
            assertTrue(tall.getHeight() <= 600 && tall.getWidth() <= 1000, tall.getWidth() + "x" + tall.getHeight());
            assertTrue(tall.getY() >= 0 && tall.getY() + tall.getHeight() <= 600);
            tall.close();
            return null;
        });
    }

    @Test
    void homeScrollsInsteadOfClippingOnALowWindow() throws Exception {
        HomeView home = fx(() -> {
            HomeView view = new HomeView(path -> { });
            inScene(view, 900, 420);
            return view;
        });

        assertTrue(fx(() -> home.getContent().getBoundsInLocal().getHeight() > home.getViewportBounds().getHeight()),
                "содержимое влезло в низкое окно — проверка прокрутки ничего не доказывает");
        assertTrue(fx(() -> verticalBarVisible(home)), "на низком окне нет полосы прокрутки");
        // Squeezed labels turn into "...": every wrapped text must get the height it asks for.
        assertEquals(List.of(), fx(() -> {
            List<String> squeezed = new ArrayList<>();
            for (Node node : home.lookupAll(".label")) {
                if (node instanceof Label label && label.isWrapText() && label.getHeight() + 1 < label.prefHeight(label.getWidth())) {
                    squeezed.add(label.getText());
                }
            }
            return squeezed;
        }));

        fx(() -> {
            home.setVvalue(1);
            return null;
        });
        write("1b-home-low-scrolled", fx(() -> home.getScene().snapshot(null)));
    }

    @Test
    void homeHasNoScrollBarOnATallWindow() throws Exception {
        HomeView home = fx(() -> {
            HomeView view = new HomeView(path -> { });
            inScene(view, 1000, 1000);
            return view;
        });

        assertFalse(fx(() -> verticalBarVisible(home)));
    }

    @Test
    void longTimelineIsBuiltInPortions() throws Exception {
        List<Finding> events = new ArrayList<>();
        for (int i = 0; i < 300; i++) {
            events.add(new Finding(Source.DYNAMIC, Category.REFLECTION, RiskLevel.MEDIUM, "x.Loader", "run",
                    "событие " + i, List.of("time=2026-01-01T10:00:00Z", "stack=a.B.c(B.java:1)")));
        }
        ScanReport report = new ScanReport(new ScanReport.Target("big.jar", 10, "00"), Verdict.REVIEW,
                List.of("много событий"), new ScanReport.Run(true, null, 0, false, 1000, "w", false),
                List.of(), List.of(), events, List.of(), Map.of(), null);
        ReportView view = fx(() -> {
            ReportView created = new ReportView(report);
            inScene(created, 1100, 800);
            return created;
        });

        assertEquals(Paged.PAGE, fx(() -> view.page().lookupAll(".finding").size()),
                "300 событий построены разом: окно зависнет на слабой машине");
        fx(() -> {
            for (Node node : view.page().lookupAll(".button")) {
                if (node instanceof Button b && b.getText().startsWith("Показать ещё")) {
                    b.fire();
                    break;
                }
            }
            return null;
        });
        assertEquals(2 * Paged.PAGE, fx(() -> view.page().lookupAll(".finding").size()));
        assertTrue(fx(() -> view.page().lookupAll(".stack-frame").isEmpty()),
                "кадры стека строятся только при раскрытии");
    }

    @Test
    void libraryNoiseAndRepeatedEventsAreCollapsedInTheWindow() throws Exception {
        List<Finding> events = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            events.add(new Finding(Source.DYNAMIC, Category.REFLECTION, RiskLevel.LOW, "x.Loader", "run",
                    "Загрузка класса по имени: x.Hidden", List.of("time=2026-01-01T10:00:0" + (i % 10) + "Z")));
        }
        ScanReport report = new ScanReport(new ScanReport.Target("noisy.jar", 10, "00"), Verdict.REVIEW,
                List.of("много шума"), new ScanReport.Run(true, null, 0, false, 1000, "w", false),
                List.of(), List.of(), events, List.of(), Map.of(), null,
                List.of(new ScanReport.LibraryGroup("Kotlin", 412, RiskLevel.LOW, List.of("чтение файла"))),
                new ScanReport.Bloat(900, 1000, List.of("Kotlin: 900")));
        ReportView view = fx(() -> {
            ReportView created = new ReportView(report);
            inScene(created, 1100, 800);
            return created;
        });

        List<String> labels = fx(() -> {
            List<String> out = new ArrayList<>();
            for (Node node : view.page().lookupAll(".label")) {
                if (node instanceof Labeled labeled) {
                    out.add(labeled.getText());
                }
            }
            return out;
        });
        assertEquals(1, fx(() -> view.page().lookupAll(".finding").size()),
                "одинаковые события должны стать одной карточкой");
        assertTrue(labels.contains("× 50"), labels.toString());
        assertTrue(labels.contains("Kotlin") && labels.contains("412"), labels.toString());
        assertTrue(labels.contains(ScanReport.Bloat.TITLE), labels.toString());
        shotNode("6-noise-collapsed", view);
    }

    @Test
    void homeThenScanThenReportThenBackHome() throws Exception {
        pause(600);
        shot("1-home", scene());
        assertTrue(find(".drop-zone").isPresent(), "на стартовом экране нет области для jar");
        assertTrue(buttonVisible("Выбрать файл"));
        assertFalse(buttonVisible("Экспорт HTML"), "экспорт не должен быть виден до отчёта");
        assertFalse(buttonVisible("Экспорт JSON"), "экспорт JSON не должен быть виден до отчёта");

        fx(() -> {
            app.startScan(SAMPLES_DIR.resolve("loader-sample.jar"));
            return null;
        });
        pause(250);
        shot("2-progress", scene());
        assertTrue(find(".progress-card").isPresent(), "после выбора файла нет экрана прогресса");

        await(() -> lookup(".report").isPresent(), 120);
        pause(700);

        Node report = find(".report").orElseThrow();
        shot("3-report-window", scene());
        shotNode("4-report-full", ((ReportView) report).page());

        assertEquals("Опасно", texts(".hero-title").get(0));
        assertTrue(texts(".section-title").contains("Таймлайн динамических событий"), texts(".section-title").toString());
        assertTrue(texts(".section-title").contains("Статические находки"));
        assertTrue(texts(".section-title").contains("Статика нашла — динамика подтвердила"));
        assertFalse(texts(".tl-time").isEmpty(), "в таймлайне нет времени событий");
        assertTrue(buttonVisible("Экспорт HTML"), "после отчёта нет кнопки экспорта");
        assertTrue(buttonVisible("Экспорт JSON"), "после отчёта нет кнопки экспорта JSON");
        assertTrue(buttonVisible("Новая проверка"));

        fx(() -> {
            button("Новая проверка").fire();
            return null;
        });
        pause(300);
        assertTrue(find(".drop-zone").isPresent(), "«Новая проверка» не вернула на стартовый экран");
        assertFalse(buttonVisible("Экспорт HTML"));
    }

    @Test
    void hideVmToggleIsOffByDefaultWarnsAndGoesIntoScanOptions() throws Exception {
        HomeView home = fx(() -> {
            HomeView view = new HomeView(path -> { });
            inScene(view, 1000, 900);
            return view;
        });
        List<ToggleSwitch> toggles = fx(() -> home.lookupAll(".toggle-switch").stream()
                .map(node -> (ToggleSwitch) node).toList());
        assertEquals(2, toggles.size());
        ToggleSwitch staticOnly = toggles.get(0);
        ToggleSwitch hideVm = toggles.get(1);

        assertFalse(fx(() -> home.options().hideVm()), "по умолчанию опция выключена");
        assertTrue(fx(() -> home.lookupAll(".option-warning").stream().anyMatch(node -> node.isVisible())),
                "рядом с переключателем нет предупреждения");

        fx(() -> {
            hideVm.toggle();
            return null;
        });
        assertTrue(fx(() -> home.options().hideVm()));

        // Without a run there is nothing to hide the machine from.
        fx(() -> {
            staticOnly.toggle();
            return null;
        });
        assertFalse(fx(() -> home.options().hideVm()));
    }

    @Test
    void serverModeIsOffByDefaultAndBringsTheTemplateFolderAndTheLongTimeout() throws Exception {
        HomeView home = fx(() -> {
            HomeView view = new HomeView(path -> { });
            inScene(view, 1000, 1100);
            return view;
        });
        ToggleButton serverMode = fx(() -> home.lookupAll(".toggle-button").stream()
                .map(node -> (ToggleButton) node)
                .filter(button -> button.getText().equals("Сервер загрузчика"))
                .findFirst().orElseThrow());
        assertFalse(fx(() -> home.options().viaServer()), "по умолчанию — старый режим");
        assertFalse(fx(() -> buttonIn(home, "Выбрать папку").getParent().getParent().isVisible()),
                "выбор шаблона виден без режима сервера");

        fx(() -> {
            serverMode.fire();
            return null;
        });
        Scan.Options options = fx(home::options);
        assertTrue(options.viaServer());
        assertNull(options.serverTemplate(), "отдельный шаблон не выбран — он берётся из библиотеки");
        assertEquals(TemplateLibrary.defaultDir(), options.serverTemplates());
        assertEquals(Scan.DEFAULT_SERVER_TIMEOUT, options.timeout());
        assertTrue(fx(() -> buttonIn(home, "Выбрать папку").getParent().getParent().isVisible()));
        write("1c-home-server-mode", fx(() -> home.getScene().snapshot(null)));

        // Without a run there is no mode: static-only switches it off for Scan.
        fx(() -> {
            ((ToggleSwitch) home.lookup(".toggle-switch")).toggle();
            return null;
        });
        assertFalse(fx(() -> home.options().viaServer()));
    }

    @Test
    void dockerModeRunsInTheSandboxAndHidesTheWarningAboutThisMachine() throws Exception {
        HomeView home = fx(() -> {
            HomeView view = new HomeView(path -> { });
            inScene(view, 1000, 1100);
            return view;
        });
        ToggleButton dockerMode = fx(() -> home.lookupAll(".toggle-button").stream()
                .map(node -> (ToggleButton) node)
                .filter(button -> button.getText().equals("Docker"))
                .findFirst().orElseThrow());
        assertFalse(fx(() -> home.options().dockerSandbox()), "по умолчанию — обычный запуск");
        assertTrue(fx(() -> home.lookup(".note-warning").isVisible()));

        fx(() -> {
            dockerMode.fire();
            return null;
        });
        Scan.Options options = fx(home::options);
        assertTrue(options.dockerSandbox());
        assertFalse(options.viaServer());
        assertFalse(options.dockerPullAllowed(), "образ скачивается только после отдельного согласия");
        assertTrue(options.withDockerPull(true).dockerPullAllowed());
        assertFalse(fx(() -> home.lookup(".note-warning").isVisible()),
                "в песочнице jar не запускается на этой машине");
        write("1d-home-docker-mode", fx(() -> home.getScene().snapshot(null)));

        fx(() -> {
            ((ToggleSwitch) home.lookup(".toggle-switch")).toggle();
            return null;
        });
        assertFalse(fx(() -> home.options().dockerSandbox()), "без запуска нет и песочницы");
    }

    @Test
    void virtualBoxModeNeedsTheMachineAndTheUserAndHidesTheWarningAboutThisMachine() throws Exception {
        HomeView home = fx(() -> {
            HomeView view = new HomeView(path -> { });
            inScene(view, 1000, 1200);
            return view;
        });
        ToggleButton virtualBoxMode = fx(() -> home.lookupAll(".toggle-button").stream()
                .map(node -> (ToggleButton) node)
                .filter(button -> button.getText().equals("VirtualBox"))
                .findFirst().orElseThrow());
        assertNull(fx(() -> home.options().virtualBox()), "по умолчанию — обычный запуск");
        assertNull(fx(home::virtualBoxMissing), "в другом режиме машина не нужна");

        fx(() -> {
            virtualBoxMode.fire();
            return null;
        });
        assertEquals("Укажите машину VirtualBox, в клоне которой запускать jar", fx(home::virtualBoxMissing));
        List<TextField> fields = fx(() -> home.lookupAll(".text-field").stream()
                .filter(Node::isVisible)
                .filter(node -> node instanceof TextField field && field.isEditable())
                .map(node -> (TextField) node)
                .toList());
        assertEquals(4, fields.size(), "машина, снимок, пользователь, пароль");
        fx(() -> {
            fields.get(0).setText("Win11 sandbox");
            return null;
        });
        assertEquals("Укажите пользователя гостя VirtualBox", fx(home::virtualBoxMissing));
        fx(() -> {
            fields.get(2).setText("tester");
            fields.get(3).setText("secret");
            return null;
        });
        assertNull(fx(home::virtualBoxMissing));
        Scan.Options options = fx(home::options);
        assertEquals("Win11 sandbox", options.virtualBox().name());
        assertNull(options.virtualBox().snapshot(), "снимок не задан — берётся текущий");
        assertEquals("tester", options.virtualBox().user());
        assertEquals("secret", options.virtualBox().password());
        assertFalse(options.virtualBox().toString().contains("secret"), "пароль не попадает в строки");
        assertFalse(options.dockerSandbox());
        assertFalse(options.viaServer());
        assertFalse(fx(() -> home.lookup(".note-warning").isVisible()),
                "в песочнице jar не запускается на этой машине");
        write("1e-home-virtualbox-mode", fx(() -> home.getScene().snapshot(null)));

        fx(() -> {
            ((ToggleSwitch) home.lookup(".toggle-switch")).toggle();
            return null;
        });
        assertNull(fx(() -> home.options().virtualBox()), "без запуска нет и песочницы");
        assertNull(fx(home::virtualBoxMissing));
    }

    @Test
    void theDockerPullDialogDownloadsNothingUntilAsked() throws Exception {
        DockerPullDialog dialog = fx(() -> {
            DockerPullDialog view = new DockerPullDialog("eclipse-temurin:21-jre");
            inScene(view, 700, 400);
            return view;
        });
        assertFalse(fx(dialog::confirmed));
        fx(() -> {
            dialog.pullButton().fire();
            return null;
        });
        assertTrue(fx(dialog::confirmed));
    }

    @Test
    void theInstallDialogDownloadsNothingUntilTheEulaIsAccepted() throws Exception {
        // Only a plan on the screen: nothing is downloaded, no address of it is ever opened by the test.
        InstallPlan plan = new InstallPlan(LoaderType.FABRIC, Version.of("1.21.1"), Version.of("0.16.9"),
                URI.create("https://meta.fabricmc.net/fake/fabric-installer.jar"), 2_500_000,
                Path.of("servers"), Path.of(System.getProperty("java.home")), 21,
                URI.create("https://example.invalid/eula"));
        List<String> opened = new ArrayList<>();
        InstallDialog dialog = fx(() -> {
            InstallDialog view = new InstallDialog(plan, opened::add);
            // The same frame as InstallDialog.show gives it.
            StackPane root = new StackPane(view);
            root.getStyleClass().add("progress-screen");
            inScene(root, 760, 760);
            return view;
        });

        assertTrue(fx(() -> dialog.installButton().isDisabled()), "установка доступна без принятой лицензии");
        assertTrue(fx(() -> labelsIn(dialog).stream().anyMatch(text -> text.contains("принадлежит Mojang"))));
        assertTrue(fx(() -> labelsIn(dialog).stream().anyMatch(text -> text.contains("meta.fabricmc.net"))));
        fx(() -> {
            // A link-looking button: the text of the licence opens in the browser, it is never downloaded.
            ((Button) dialog.lookup(".link-button")).fire();
            return null;
        });
        assertEquals(List.of("https://example.invalid/eula"), opened);
        write("1d-install-dialog", fx(() -> dialog.getScene().snapshot(null)));

        fx(() -> {
            dialog.consent().toggle();
            return null;
        });
        assertFalse(fx(() -> dialog.installButton().isDisabled()));
        fx(() -> {
            dialog.installButton().fire();
            return null;
        });
        assertTrue(fx(dialog::confirmed));
    }

    @Test
    void theInstallStepIsShownOnlyWhenTheInstallIsAllowed() throws Exception {
        Path jar = SAMPLES_DIR.resolve("fabric-mod-sample.jar");
        Scan.Options server = new Scan.Options(Scan.DEFAULT_SERVER_TIMEOUT, false, null, false, true, null, null);
        ProgressView plain = fx(() -> new ProgressView(jar, server, () -> { }));
        ProgressView installing = fx(() -> new ProgressView(jar, server.withInstall(true), () -> { }));

        assertFalse(fx(() -> labelsIn(plain).contains("Установка сервера")), "обычная проверка что-то скачивает");
        assertTrue(fx(() -> labelsIn(installing).contains("Установка сервера")));
        fx(() -> {
            installing.setPhase(Scan.Phase.SERVER_INSTALL);
            installing.setDetail("Скачиваю установщик Fabric: 40%");
            return null;
        });
        assertEquals(ProgressView.StepState.ACTIVE, fx(() -> installing.state(Scan.Phase.SERVER_INSTALL)));
        assertTrue(fx(() -> labelsIn(installing).contains("Скачиваю установщик Fabric: 40%")));
        fx(() -> {
            plain.stop();
            installing.stop();
            return null;
        });
    }

    private static List<String> labelsIn(Node root) {
        return root.lookupAll(".label").stream()
                .filter(node -> node instanceof Labeled)
                .map(node -> ((Labeled) node).getText())
                .filter(text -> text != null)
                .toList();
    }

    private static Button buttonIn(Node root, String text) {
        return root.lookupAll(".button").stream()
                .map(node -> (Button) node)
                .filter(button -> button.getText().equals(text))
                .findFirst().orElseThrow();
    }

    @Test
    void staticOnlyProgressSkipsRun() throws Exception {
        Scan.Options options = new Scan.Options(Duration.ofSeconds(20), true, null);
        ProgressView view = fx(() -> new ProgressView(SAMPLES_DIR.resolve("loader-sample.jar"), options, () -> { }));

        assertEquals(ProgressView.StepState.SKIPPED, fx(() -> view.state(Scan.Phase.DYNAMIC_RUN)));
        assertEquals(ProgressView.StepState.SKIPPED, fx(() -> view.state(Scan.Phase.DUMPS_ANALYSIS)));

        fx(() -> {
            view.setPhase(Scan.Phase.STATIC_ANALYSIS);
            return null;
        });
        assertEquals(ProgressView.StepState.ACTIVE, fx(() -> view.state(Scan.Phase.STATIC_ANALYSIS)));

        fx(() -> {
            view.setPhase(Scan.Phase.REPORT);
            view.stop();
            return null;
        });
        assertEquals(ProgressView.StepState.DONE, fx(() -> view.state(Scan.Phase.STATIC_ANALYSIS)));
        assertEquals(ProgressView.StepState.SKIPPED, fx(() -> view.state(Scan.Phase.DYNAMIC_RUN)));
        assertEquals(ProgressView.StepState.ACTIVE, fx(() -> view.state(Scan.Phase.REPORT)));
    }

    @Test
    void phaseWithoutRunMarksSkippedStepsAsSkipped() throws Exception {
        Scan.Options options = new Scan.Options(Duration.ofSeconds(20), false, null);
        ProgressView view = fx(() -> new ProgressView(SAMPLES_DIR.resolve("loader-sample.jar"), options, () -> { }));

        // A jar without Main-Class: the run never started, the report follows right after static analysis.
        fx(() -> {
            view.setPhase(Scan.Phase.STATIC_ANALYSIS);
            view.setPhase(Scan.Phase.REPORT);
            view.stop();
            return null;
        });

        assertEquals(ProgressView.StepState.DONE, fx(() -> view.state(Scan.Phase.STATIC_ANALYSIS)));
        assertEquals(ProgressView.StepState.SKIPPED, fx(() -> view.state(Scan.Phase.DYNAMIC_RUN)));
        assertEquals(ProgressView.StepState.SKIPPED, fx(() -> view.state(Scan.Phase.DUMPS_ANALYSIS)));
    }

    @Test
    void reportOfUnrunnableModShowsNoticeUnderVerdict() throws Exception {
        Path dir = Files.createTempDirectory("jarprobe-gui-mod");
        Path mod = dir.resolve("quiet-fabric-mod.jar");
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(mod), new Manifest())) {
            out.putNextEntry(new JarEntry("fabric.mod.json"));
            out.write("{\"schemaVersion\":1,\"id\":\"quiet\",\"version\":\"1\"}".getBytes(StandardCharsets.UTF_8));
            out.closeEntry();
        }
        fx(() -> {
            app.startScan(mod);
            return null;
        });
        await(() -> lookup(".report").isPresent(), 60);
        pause(500);

        assertTrue(texts(".option-title").contains(ScanReport.UnverifiedMod.TITLE), texts(".option-title").toString());
        assertEquals(1, fx(() -> stage.getScene().getRoot().lookupAll(".note-warning").size()));
        ReportView view = (ReportView) find(".report").orElseThrow();
        // The block sits right under the verdict.
        assertTrue(fx(() -> view.page().getChildren().get(1).getStyleClass().contains("note-warning")));
        shot("5-report-unverified-mod", scene());

        fx(() -> {
            button("Новая проверка").fire();
            return null;
        });
        pause(300);
        // The ordinary report has no such block - checked on the first test thread: a sample with Main-Class.
        fx(() -> {
            app.startScan(SAMPLES_DIR.resolve("loader-sample.jar"));
            return null;
        });
        await(() -> lookup(".report").isPresent(), 120);
        assertEquals(0, fx(() -> stage.getScene().getRoot().lookupAll(".note-warning").size()));
        fx(() -> {
            button("Новая проверка").fire();
            return null;
        });
    }

    // ---------- helpers ----------

    /** A scene for a view built outside the window: styles applied and layout done, so that sizes are real. */
    private static void inScene(Region view, double width, double height) {
        Scene scene = new Scene(view, width, height);
        scene.getStylesheets().add(WindowFlowTest.class.getResource("/io/github/elarnn/jarprobe/gui/jarprobe.css")
                .toExternalForm());
        view.applyCss();
        view.layout();
    }

    private static boolean verticalBarVisible(ScrollPane pane) {
        for (Node node : pane.lookupAll(".scroll-bar")) {
            if (node instanceof ScrollBar bar && bar.getOrientation() == Orientation.VERTICAL && bar.isVisible()) {
                return true;
            }
        }
        return false;
    }

    private static <T> T fx(Callable<T> action) throws Exception {
        CompletableFuture<T> result = new CompletableFuture<>();
        Platform.runLater(() -> {
            try {
                result.complete(action.call());
            } catch (Throwable e) {
                result.completeExceptionally(e);
            }
        });
        return result.get(60, TimeUnit.SECONDS);
    }

    private static void await(Callable<Boolean> condition, long seconds) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
        while (!fx(condition)) {
            assertTrue(System.nanoTime() < deadline, "не дождались за " + seconds + " с");
            Thread.sleep(100);
        }
    }

    private static void pause(long millis) throws InterruptedException {
        Thread.sleep(millis);
    }

    private static Scene scene() throws Exception {
        return fx(() -> stage.getScene());
    }

    /** Only from the JavaFX thread. */
    private static Optional<Node> lookup(String selector) {
        return Optional.ofNullable(stage.getScene().getRoot().lookup(selector));
    }

    private static Optional<Node> find(String selector) throws Exception {
        return fx(() -> lookup(selector));
    }

    private static List<String> texts(String selector) throws Exception {
        return fx(() -> {
            List<String> out = new ArrayList<>();
            for (Node node : stage.getScene().getRoot().lookupAll(selector)) {
                if (node instanceof Labeled labeled) {
                    out.add(labeled.getText());
                }
            }
            return out;
        });
    }

    private static Button button(String text) {
        for (Node node : stage.getScene().getRoot().lookupAll(".button")) {
            if (node instanceof Button button && text.equals(button.getText())) {
                return button;
            }
        }
        throw new AssertionError("нет кнопки «" + text + "»");
    }

    private static boolean buttonVisible(String text) throws Exception {
        return fx(() -> {
            for (Node node : stage.getScene().getRoot().lookupAll(".button")) {
                if (node instanceof Button button && text.equals(button.getText())) {
                    return button.isVisible() && isShowing(button);
                }
            }
            return false;
        });
    }

    private static boolean isShowing(Node node) {
        for (Node n = node; n != null; n = n.getParent()) {
            if (!n.isVisible()) {
                return false;
            }
        }
        return true;
    }

    private static void shot(String name, Scene scene) throws Exception {
        write(name, fx(() -> scene.snapshot(null)));
    }

    private static void shotNode(String name, Node node) throws Exception {
        write(name, fx(() -> {
            SnapshotParameters parameters = new SnapshotParameters();
            parameters.setFill(Color.web("#0f1218"));
            return node.snapshot(parameters, null);
        }));
    }

    private static void write(String name, WritableImage image) throws IOException {
        int width = (int) image.getWidth();
        int height = (int) image.getHeight();
        BufferedImage out = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        PixelReader pixels = image.getPixelReader();
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                out.setRGB(x, y, pixels.getArgb(x, y));
            }
        }
        assertNotNull(out);
        ImageIO.write(out, "png", SHOTS.resolve(name + ".png").toFile());
    }
}
