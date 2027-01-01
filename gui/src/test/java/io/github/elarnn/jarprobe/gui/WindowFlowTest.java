/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.gui;

import io.github.elarnn.jarprobe.cli.Scan;
import io.github.elarnn.jarprobe.cli.loader.LoaderType;
import io.github.elarnn.jarprobe.cli.loader.TemplateLibrary;
import io.github.elarnn.jarprobe.cli.loader.Version;
import io.github.elarnn.jarprobe.cli.loader.install.ClientInstaller;
import io.github.elarnn.jarprobe.cli.loader.install.DownloadCache;
import io.github.elarnn.jarprobe.cli.loader.install.InstallPlan;
import io.github.elarnn.jarprobe.cli.ScanReport;
import io.github.elarnn.jarprobe.cli.Verdict;
import io.github.elarnn.jarprobe.core.Category;
import io.github.elarnn.jarprobe.core.Finding;
import io.github.elarnn.jarprobe.core.Lang;
import io.github.elarnn.jarprobe.core.RiskLevel;
import io.github.elarnn.jarprobe.core.Source;
import javafx.application.Platform;
import javafx.event.Event;
import javafx.geometry.Orientation;
import javafx.geometry.Rectangle2D;
import javafx.scene.Group;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.SnapshotParameters;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.Labeled;
import javafx.scene.control.ListCell;
import javafx.scene.control.ScrollBar;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.ToggleButton;
import javafx.scene.image.PixelReader;
import javafx.scene.image.WritableImage;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.stage.Screen;
import javafx.stage.Stage;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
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
                if (node instanceof Label label && isShowing(label) && label.isWrapText() && label.getHeight() + 1 < label.prefHeight(label.getWidth())) {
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
                    "событие " + i, List.of("time=2026-01-01T10:00:00Z", "at a.B.c(B.java:1)")));
        }
        ScanReport report = new ScanReport(new ScanReport.Target("big.jar", 10, "00"), Verdict.REVIEW,
                List.of("много событий"), new ScanReport.Run(true, null, 0, false, 1000, "w", false),
                List.of(), List.of(), events, List.of(), Map.of(), null);
        ReportView view = fx(() -> {
            ReportView created = new ReportView(report);
            inScene(created, 1100, 800);
            return created;
        });

        // Only what fits on the screen is built: a report of thousands of cards scrolls like a short one.
        int built = fx(() -> view.lookupAll(".finding").size());
        assertTrue(built > 0 && built < 20, "построено карточек: " + built);
        assertEquals(Paged.PAGE, fx(() -> view.page().lookupAll(".finding").size()),
                "длинный таймлайн идёт порциями, иначе под ним не найти статику");

        int rows = fx(() -> view.list().getItems().size());
        fx(() -> {
            view.list().scrollTo(rows - 1);
            view.layout();
            for (Node node : view.lookupAll(".button")) {
                if (node instanceof Button b && b.getText().startsWith("Показать ещё") && isShowing(b)) {
                    b.fire();
                    return null;
                }
            }
            throw new AssertionError("нет кнопки «Показать ещё»");
        });
        assertEquals(rows + Paged.PAGE, fx(() -> view.list().getItems().size()));
        assertEquals(2 * Paged.PAGE, fx(() -> view.page().lookupAll(".finding").size()));
        assertTrue(fx(() -> view.lookupAll(".stack-frame").isEmpty()),
                "кадры стека строятся только при раскрытии");
    }

    @Test
    void anOpenedStackMakesItsRowTallerWithoutCoveringTheNextOne() throws Exception {
        List<Finding> events = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            events.add(new Finding(Source.DYNAMIC, Category.REFLECTION, RiskLevel.MEDIUM, "x.Loader", "run" + i,
                    "событие " + i, List.of("time=2026-01-01T10:00:00Z", "at a.B.c(B.java:1)",
                    "at a.B.d(B.java:2)", "at a.B.e(B.java:3)", "at a.B.f(B.java:4)")));
        }
        ScanReport report = new ScanReport(new ScanReport.Target("stack.jar", 10, "00"), Verdict.REVIEW,
                List.of("стек"), new ScanReport.Run(true, null, 0, false, 1000, "w", false),
                List.of(), List.of(), events, List.of(), Map.of(), null);
        ReportView view = fx(() -> {
            ReportView created = new ReportView(report);
            inScene(created, 1100, 800);
            return created;
        });
        fx(() -> {
            view.list().scrollTo(6);
            view.layout();
            Button stack = view.lookupAll(".link-button").stream()
                    .filter(node -> node instanceof Button && isShowing(node))
                    .map(node -> (Button) node)
                    .findFirst().orElseThrow();
            stack.fire();
            view.layout();
            return null;
        });

        assertEquals(4L, fx(() -> view.lookupAll(".stack-frame").stream().filter(WindowFlowTest::isShowing).count()));
        assertEquals(List.of(), fx(() -> {
            List<Region> cells = view.lookupAll(".report-row").stream()
                    .filter(node -> node.isVisible() && ((ListCell<?>) node).getItem() != null)
                    .map(node -> (Region) node)
                    .sorted(Comparator.comparingDouble(Region::getLayoutY))
                    .toList();
            List<String> problems = new ArrayList<>();
            for (int i = 1; i < cells.size(); i++) {
                Region above = cells.get(i - 1);
                if (cells.get(i).getLayoutY() + 0.5 < above.getLayoutY() + above.getHeight()) {
                    problems.add(i + ": " + above.getLayoutY() + "+" + above.getHeight() + " > " + cells.get(i).getLayoutY());
                }
                if (above.getHeight() + 0.5 < above.prefHeight(above.getWidth())) {
                    problems.add(i + ": сжата до " + above.getHeight() + " из " + above.prefHeight(above.getWidth()));
                }
            }
            return problems;
        }));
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
        assertTrue(labels.contains(ScanReport.Bloat.title()), labels.toString());
        shotNode("6-noise-collapsed", view);
    }

    private void chooseLocalRun() {
        var root = stage.getScene().getRoot();
        var local = (ToggleButton) root.lookup("#local-mode");
        if (!local.isSelected()) local.fire();
    }

    @Test
    void clientModeWorksInBothEnvironments() throws Exception {
        fx(() -> {
            var home = new HomeView(path -> {});
            inScene(home, 1000, 1100);
            var client = (ToggleButton) home.lookup("#client-mode");
            assertFalse(home.clientSelected());
            client.fire();
            assertTrue(home.clientSelected());
            assertFalse(home.options().viaServer());
            assertTrue(home.options().sandbox());
            ((ToggleButton) home.lookup("#local-mode")).fire();
            boolean supported = ClientInstaller.localSupported();
            assertEquals(supported, home.clientSelected());
            assertEquals(!supported, client.isDisabled());
            if (supported) {
                assertFalse(home.options().sandbox());
                assertEquals(Scan.DEFAULT_SERVER_TIMEOUT, home.options().timeout());
            }
            return null;
        });
    }

    @Test
    void sandboxIsTheDefaultAndOnlyTheLocalRunIsWarnedAbout() throws Exception {
        HomeView home = fx(() -> {
            var view = new HomeView(path -> {});
            inScene(view, 1000, 1100);
            assertTrue(view.options().sandbox());
            assertFalse(isShowing(view.lookup(".note-warning")));
            ((ToggleButton) view.lookup("#local-mode")).fire();
            assertFalse(view.options().sandbox());
            assertTrue(isShowing(view.lookup(".note-warning")));
            return view;
        });
        pause(200);
        shotNode("1h-home-local", home);
        fx(() -> {
            ((ToggleButton) home.lookup("#sandbox-mode")).fire();
            assertTrue(home.options().sandbox());
            assertFalse(isShowing(home.lookup(".note-warning")));
            return null;
        });
    }

    @Test
    void folderToReportAndBack() throws Exception {
        fx(() -> {
            ((ToggleSwitch) lookup(".toggle-switch").orElseThrow()).toggle();
            app.startBatch(List.of(SAMPLES_DIR));
            return null;
        });
        await(() -> lookup(".batch-table").isPresent(),30);
        pause(300);
        shot("7-batch",scene());
        fx(() -> { button("Открыть отчёт").fire(); return null; });
        await(() -> lookup(".report").isPresent(),10);
        assertTrue(buttonVisible("К списку"));
        fx(() -> { button("К списку").fire(); return null; });
        assertTrue(find(".batch-table").isPresent());
        fx(() -> { button("Новая проверка").fire(); return null; });
        assertTrue(find(".drop-zone").isPresent());
        fx(() -> { ((ToggleSwitch) lookup(".toggle-switch").orElseThrow()).toggle(); return null; });
    }

    @Test
    void aFolderIsRunOnlyAfterTheQuestion() throws Exception {
        fx(() -> {
            chooseLocalRun();
            app.startBatch(List.of(SAMPLES_DIR));
            return null;
        });
        await(() -> lookup(".question").isPresent(), 30);
        pause(400);
        shot("7-queue-question", scene());
        assertTrue(buttonVisible("Принимаю EULA"), "в папке есть моды: нужна лицензия Minecraft");
        assertTrue(texts(".note-text").stream().anyMatch(text -> text.contains("на сервере — ")
                && text.contains("как программа — ")), texts(".note-text").toString());
        fx(() -> { button("Отмена").fire(); return null; });
        await(() -> lookup(".question").isEmpty(), 10);
        assertTrue(find(".drop-zone").isPresent(), "после отмены ничего не запускается");
    }

    @Test
    void theQueueRunsProgramsAndShowsHowTheyRan() throws Exception {
        fx(() -> {
            chooseLocalRun();
            app.startBatch(List.of(SAMPLES_DIR.resolve("loader-sample.jar"), SAMPLES_DIR.resolve("net-sample.jar")));
            return null;
        });
        await(() -> lookup(".question").isPresent(), 30);
        fx(() -> { button("Запустить").fire(); return null; });
        await(() -> lookup(".batch-table").isPresent(), 120);
        pause(300);
        shot("7-queue-results", scene());
        List<String> cells = texts(".table-cell");
        assertEquals(2, cells.stream().filter("Программа"::equals).count(), cells.toString());
        // The bar on top has a hidden button with the same text.
        fx(() -> {
            lookup(".progress-screen").orElseThrow().lookupAll(".button").stream().map(Button.class::cast)
                    .filter(button -> button.getText().equals("Новая проверка")).findFirst().orElseThrow().fire();
            return null;
        });
        assertTrue(find(".drop-zone").isPresent());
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
            chooseLocalRun();
            app.startScan(SAMPLES_DIR.resolve("loader-sample.jar"));
            return null;
        });
        pause(250);
        shot("2-progress", scene());
        assertTrue(find(".progress-card").isPresent(), "после выбора файла нет экрана прогресса");

        await(() -> lookup(".report").isPresent(), 120);
        pause(700);

        ReportView report = (ReportView) find(".report").orElseThrow();
        shot("3-report-window", scene());
        shotNode("4-report-full", fullPage(report));

        assertEquals("Опасно", texts(".hero-title").get(0));
        List<String> sections = pageTexts(report, ".section-title");
        assertTrue(sections.contains("Таймлайн динамических событий"), sections.toString());
        assertTrue(sections.contains("Статические находки"));
        assertTrue(sections.contains("Статика нашла — динамика подтвердила"));
        assertFalse(pageTexts(report, ".tl-time").isEmpty(), "в таймлайне нет времени событий");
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
    void theLanguageSwitchRebuildsTheWindowInEnglishAndIsOnlyOnTheHomeScreen() throws Exception {
        assertTrue(toggleVisible("EN"), "no language switch on the home screen");
        assertTrue(buttonVisible("Очистить кеш"), "no cache button on the home screen");
        try {
            fx(() -> {
                toggle("EN").fire();
                return null;
            });
            pause(300);
            assertEquals(Lang.EN, Lang.current());
            assertEquals(Optional.of(Lang.EN), Settings.language(Settings.file()), "the choice is not remembered");
            assertTrue(buttonVisible("Choose a file"), "the home screen is not rebuilt in English");
            assertTrue(texts(".title-xl").contains("Check a jar before installing it"), texts(".title-xl").toString());
            shot("7-home-english", scene());

            fx(() -> {
                chooseLocalRun();
            app.startScan(SAMPLES_DIR.resolve("loader-sample.jar"));
                return null;
            });
            await(() -> lookup(".report").isPresent(), 120);
            pause(700);
            shot("8-report-english", scene());
            assertEquals("Dangerous", texts(".hero-title").get(0));
            List<String> sections = pageTexts((ReportView) find(".report").orElseThrow(), ".section-title");
            assertTrue(sections.contains("Static findings"), sections.toString());
            assertTrue(buttonVisible("Export HTML"));
            assertFalse(toggleVisible("EN"), "the language must not change on a report");
            assertFalse(buttonVisible("Clear cache"), "the cache is cleared from the home screen only");

            fx(() -> {
                button("New check").fire();
                return null;
            });
            pause(300);
            assertTrue(toggleVisible("EN"));
        } finally {
            fx(() -> {
                app.switchLanguage(Lang.RU);
                return null;
            });
        }
        pause(300);
        assertTrue(buttonVisible("Выбрать файл"), "the window did not come back to Russian");
        assertEquals(Optional.of(Lang.RU), Settings.language(Settings.file()));
    }

    @Test
    void localRunIsWarnedAboutOnceAndNotWithoutARun() throws Exception {
        HomeView home = fx(() -> {
            HomeView view = new HomeView(path -> { });
            inScene(view, 1000, 900);
            return view;
        });
        List<ToggleSwitch> toggles = fx(() -> home.lookupAll(".toggle-switch").stream()
                .map(node -> (ToggleSwitch) node).toList());
        assertEquals(1, toggles.size());
        ToggleSwitch staticOnly = toggles.get(0);

        // That the code runs on this machine is said once, in the yellow block over the run settings.
        fx(() -> {
            ((ToggleButton) home.lookup("#local-mode")).fire();
            return null;
        });
        assertEquals(1, fx(() -> home.lookupAll(".note-warning").size()));
        assertTrue(fx(() -> isShowing(home.lookup(".note-warning"))));

        fx(() -> {
            staticOnly.toggle();
            return null;
        });
        assertFalse(fx(() -> isShowing(home.lookup(".note-warning"))), "без запуска предупреждать не о чем");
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
                .filter(button -> button.getText().equals("Через сервер загрузчика"))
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
        // The long explanation of the library is in a drawer, closed at first.
        assertFalse(fx(() -> explanationShowing(home)));
        write("1c-home-server-mode", fx(() -> home.getScene().snapshot(null)));
        fx(() -> {
            buttonIn(home, "Как это работает").fire();
            return null;
        });
        assertTrue(fx(() -> explanationShowing(home)));

        // Without a run there is no mode: static-only switches it off for Scan.
        fx(() -> {
            ((ToggleSwitch) home.lookup(".toggle-switch")).toggle();
            return null;
        });
        assertFalse(fx(() -> home.options().viaServer()));
    }

    @Test
    void theCachePanelDropsDownAndDeletesOnlyWhatIsTicked(@TempDir Path temp) throws Exception {
        // Folders of its own: the test never looks into the real ~/.jarprobe.
        Path server = Files.createDirectories(temp.resolve("servers/fabric-1.21.1-0.16.14"));
        Files.writeString(server.resolve("eula.txt"), "# JarProbe\neula=true");
        Files.write(server.resolve("server.jar"), new byte[3_000_000]);
        Path client = Files.createDirectories(temp.resolve("clients/fabric-1.21.11-0.20.1"));
        Files.writeString(client.resolve("client.info"), "1.21.11\n0.20.1\n29");
        Files.write(client.resolve("client.jar"), new byte[5_000_000]);
        Files.createDirectories(temp.resolve("java/21"));
        DownloadCache cache = new DownloadCache(List.of(temp.resolve("servers")), temp.resolve("clients"),
                temp.resolve("java"));
        CachePanel dialog = fx(() -> {
            app.openCache(cache);
            return (CachePanel) lookup(".cache-panel").orElseThrow();
        });
        await(() -> !dialog.busy(), 30);

        assertEquals(3, fx(() -> dialog.boxes().size()));
        assertTrue(fx(() -> dialog.deleteButton().isDisabled()), "something is ticked before the user ticks it");
        fx(() -> {
            dialog.boxes().get(1).setSelected(true);
            return null;
        });
        assertFalse(fx(() -> dialog.deleteButton().isDisabled()));
        pause(300);
        shot("1e-cache-panel", scene());
        assertTrue(fx(() -> dialog.localToScene(dialog.getLayoutBounds()).getMaxY()) <= fx(() -> stage.getScene().getHeight()),
                "the buttons of the panel are below the window");
        fx(() -> {
            dialog.deleteButton().fire();
            return null;
        });
        await(() -> !dialog.busy(), 30);
        assertFalse(Files.exists(client));
        assertTrue(Files.exists(server.resolve("server.jar")));
        assertEquals(2, fx(() -> dialog.boxes().size()));

        fx(() -> {
            dialog.selectAll().fire();
            dialog.deleteButton().fire();
            return null;
        });
        await(() -> !dialog.busy(), 30);
        assertFalse(Files.exists(server));
        assertTrue(fx(() -> dialog.boxes().isEmpty() && dialog.selectAll().isDisabled()));
        pause(300);
        shot("1f-cache-panel-empty", scene());
        fx(() -> {
            press(KeyCode.ESCAPE);
            return null;
        });
        assertTrue(find(".cache-panel").isEmpty(), "Esc does not close the panel");
    }

    /** Only the questions themselves: accepting them would start the real sandbox. */
    @Test
    void theSandboxQuestionsAreShownInsideTheWindowAndCancelStartsNothing() throws Exception {
        for (String mode : List.of("#sandbox-mode", "#client-mode")) {
            fx(() -> {
                ToggleButton toggle = (ToggleButton) lookup(mode).orElseThrow();
                if (!toggle.isSelected()) {
                    toggle.fire();
                }
                app.startScan(SAMPLES_DIR.resolve("fabric-mod-sample.jar"));
                return null;
            });
            pause(200);
            assertTrue(find(".question").isPresent(), "no question in the window: " + mode);
            shot("1g-question" + mode.replace('#', '-'), scene());
            fx(() -> {
                button("Отмена").fire();
                return null;
            });
            assertTrue(find(".question").isEmpty());
            assertTrue(find(".drop-zone").isPresent(), "the scan started without consent");
        }
        if (ClientInstaller.localSupported()) {
            // The consent to the sandbox says nothing about a run on this machine: it has a question of its own.
            fx(() -> {
                ((ToggleButton) lookup("#client-mode").orElseThrow()).setSelected(true);
                ((ToggleButton) lookup("#local-mode").orElseThrow()).fire();
                app.startScan(SAMPLES_DIR.resolve("fabric-mod-sample.jar"));
                return null;
            });
            pause(200);
            assertTrue(find(".question").isPresent(), "a local client started without a question");
            shot("1g-question-client-local", scene());
            fx(() -> {
                button("Отмена").fire();
                return null;
            });
            assertTrue(find(".drop-zone").isPresent(), "the scan started without consent");
        }
        fx(() -> {
            // The window is shared with the other tests.
            ((ToggleButton) lookup("#ordinary-mode").orElseThrow()).setSelected(true);
            ToggleButton local = (ToggleButton) lookup("#local-mode").orElseThrow();
            if (!local.isSelected()) {
                local.fire();
            }
            return null;
        });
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
            InstallDialog view = new InstallDialog(plan, opened::add, () -> { });
            // About the smallest window: the long text scrolls, the buttons stay in sight.
            StackPane root = new StackPane(view);
            root.getStyleClass().add("progress-screen");
            inScene(root, 860, 530);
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
        Scan.Options server = new Scan.Options(Scan.DEFAULT_SERVER_TIMEOUT, false, null, true, null, null);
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
            chooseLocalRun();
            app.startScan(mod);
            return null;
        });
        await(() -> lookup(".report").isPresent(), 60);
        pause(500);

        assertTrue(texts(".option-title").contains(ScanReport.UnverifiedMod.modTitle()), texts(".option-title").toString());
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
            chooseLocalRun();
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

    private static void press(KeyCode code) {
        Event.fireEvent(stage.getScene(), new KeyEvent(KeyEvent.KEY_PRESSED, "", "", code, false, false, false, false));
    }

    private static boolean explanationShowing(HomeView home) {
        return home.lookupAll(".option-hint").stream()
                .anyMatch(node -> ((Labeled) node).getText().startsWith("Плагины и обычные") && isShowing(node));
    }

    /** The whole report page in a scene of its own: styles applied, laid out at the page width. */
    private static Node fullPage(ReportView view) throws Exception {
        return fx(() -> {
            VBox page = view.page();
            Scene scene = new Scene(new Group(page));
            scene.getStylesheets().add(WindowFlowTest.class.getResource("/io/github/elarnn/jarprobe/gui/jarprobe.css")
                    .toExternalForm());
            page.applyCss();
            page.resize(1040, page.prefHeight(1040));
            page.layout();
            return page;
        });
    }

    /** Texts of the whole report, not only of the rows on the screen. */
    private static List<String> pageTexts(ReportView view, String selector) throws Exception {
        return fx(() -> {
            List<String> out = new ArrayList<>();
            for (Node node : view.page().lookupAll(selector)) {
                if (node instanceof Labeled labeled) {
                    out.add(labeled.getText());
                }
            }
            return out;
        });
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

    private static ToggleButton toggle(String text) {
        for (Node node : stage.getScene().getRoot().lookupAll(".toggle-button")) {
            if (node instanceof ToggleButton button && text.equals(button.getText())) {
                return button;
            }
        }
        throw new AssertionError("no toggle \"" + text + "\"");
    }

    private static boolean toggleVisible(String text) throws Exception {
        return fx(() -> {
            for (Node node : stage.getScene().getRoot().lookupAll(".toggle-button")) {
                if (node instanceof ToggleButton button && text.equals(button.getText())) {
                    return isShowing(button);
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
