package io.github.elarnn.jarprobe.gui;

import io.github.elarnn.jarprobe.cli.Scan;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.SnapshotParameters;
import javafx.scene.control.Button;
import javafx.scene.control.Labeled;
import javafx.scene.image.PixelReader;
import javafx.scene.image.WritableImage;
import javafx.scene.paint.Color;
import javafx.stage.Stage;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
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
    void homeThenScanThenReportThenBackHome() throws Exception {
        pause(600);
        shot("1-home", scene());
        assertTrue(find(".drop-zone").isPresent(), "на стартовом экране нет области для jar");
        assertTrue(buttonVisible("Выбрать файл"));
        assertFalse(buttonVisible("Экспорт HTML"), "экспорт не должен быть виден до отчёта");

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

    // ---------- helpers ----------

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
