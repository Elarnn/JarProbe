package io.github.elarnn.jarprobe.gui;

import javafx.application.Platform;
import org.junit.jupiter.api.Assumptions;

/** Starting JavaFX for tests: once per JVM; without a display the test is skipped rather than failing. */
final class FxToolkit {

    private static boolean started;

    private FxToolkit() {
    }

    static synchronized void start() {
        if (started) {
            return;
        }
        try {
            Platform.startup(() -> { });
        } catch (IllegalStateException alreadyStarted) {
            // the toolkit is already running
        } catch (RuntimeException noDisplay) {
            Assumptions.abort("JavaFX не стартует (нет дисплея?): " + noDisplay);
        }
        Platform.setImplicitExit(false);
        started = true;
    }
}
