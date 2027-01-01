/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.gui;

import io.github.elarnn.jarprobe.cli.Scan;
import io.github.elarnn.jarprobe.cli.loader.install.InstallPlan;
import io.github.elarnn.jarprobe.cli.ScanReport;
import javafx.application.Platform;
import javafx.beans.property.ReadOnlyObjectProperty;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.concurrent.Task;

import java.nio.file.Path;

/**
 * Scanning in a background thread - the same Scan.run the CLI calls.
 * Cancel interrupts the thread, and Scan stops the launched jar.
 *
 * The message of the task is what is happening inside a long step: the install of a server (stage 17c).
 */
final class ScanTask extends Task<ScanReport> {

    private final Path jar;
    private final Scan.Options options;
    private final ReadOnlyObjectWrapper<Scan.Phase> phase = new ReadOnlyObjectWrapper<>(this, "phase");

    private final InstallPlan approved;

    ScanTask(Path jar, Scan.Options options) {
        this(jar, options, null);
    }

    ScanTask(Path jar, Scan.Options options, InstallPlan approved) {
        this.approved = approved;
        this.jar = jar;
        this.options = options;
    }

    /** The current step; changes on the JavaFX thread. */
    ReadOnlyObjectProperty<Scan.Phase> phaseProperty() {
        return phase.getReadOnlyProperty();
    }

    @Override
    protected ScanReport call() throws Exception {
        return Scan.runWithPlan(jar, options, approved, step -> Platform.runLater(() -> phase.set(step)), this::updateMessage);
    }
}
