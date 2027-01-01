/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.gui;

import io.github.elarnn.jarprobe.cli.BatchScan;
import io.github.elarnn.jarprobe.cli.RunQueue;
import io.github.elarnn.jarprobe.cli.Scan;
import javafx.concurrent.Task;

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CopyOnWriteArrayList;

/** {@link RunQueue} in a background thread; the message says which jar is running and what is being done with it. */
final class QueueTask extends Task<List<BatchScan.Row>> {

    private final RunQueue.Plan plan;
    private final Scan.Options options;
    private final List<BatchScan.Row> rows = new CopyOnWriteArrayList<>();

    QueueTask(RunQueue.Plan plan, Scan.Options options) {
        this.plan = plan;
        this.options = options;
    }

    /** The jars checked so far: also after the cancel. */
    List<BatchScan.Row> finishedRows() {
        return BatchScan.sorted(rows);
    }

    @Override
    protected List<BatchScan.Row> call() throws Exception {
        int total = plan.items().size();
        new RunQueue(options).run(plan, new RunQueue.Listener() {
            private String name = "";

            @Override
            public void started(int index, Path file) {
                // An interrupt may get lost inside a download: the queue must not go on after the cancel.
                if (isCancelled()) {
                    throw new CancellationException();
                }
                name = (index + 1) + " / " + total + "   " + file.getFileName();
                updateProgress(index, total);
                updateMessage(name);
            }

            @Override
            public void step(String text) {
                updateMessage(name + "   ·   " + text);
            }

            @Override
            public void finished(BatchScan.Row row) {
                rows.add(row);
            }
        });
        return finishedRows();
    }
}
