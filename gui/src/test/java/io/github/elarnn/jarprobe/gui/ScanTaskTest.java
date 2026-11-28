/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.gui;

import io.github.elarnn.jarprobe.cli.Scan;
import io.github.elarnn.jarprobe.cli.ScanReport;
import io.github.elarnn.jarprobe.cli.Verdict;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The window calls the same Scan.run as the CLI: the result of the background task is an ordinary report. */
class ScanTaskTest {

    private static final Path SAMPLES_DIR = Path.of(System.getProperty("jarprobe.samplesDir"));

    @TempDir
    Path workRoot;

    /** ScanTask reports steps via Platform.runLater - as in the window, the toolkit must be running. */
    @BeforeAll
    static void startToolkit() {
        FxToolkit.start();
    }

    @Test
    void producesTheSameReportAsCli() throws Exception {
        ScanTask task = new ScanTask(SAMPLES_DIR.resolve("loader-sample.jar"),
                new Scan.Options(Duration.ofSeconds(60), true, workRoot));
        new Thread(task).start();

        ScanReport report = task.get(120, TimeUnit.SECONDS);

        assertEquals(Verdict.SUSPICIOUS, report.verdict());
        assertTrue(report.confirmed().isEmpty());
        assertTrue(report.staticOnly().size() > 0);
    }

    @Test
    void failureIsReportedNotSwallowed() {
        ScanTask task = new ScanTask(workRoot.resolve("нет-такого.jar"),
                new Scan.Options(Duration.ofSeconds(5), true, workRoot));
        new Thread(task).start();

        assertThrows(ExecutionException.class, () -> task.get(60, TimeUnit.SECONDS));
    }
}
