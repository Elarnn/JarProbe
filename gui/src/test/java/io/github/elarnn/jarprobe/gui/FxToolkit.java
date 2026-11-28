/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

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
