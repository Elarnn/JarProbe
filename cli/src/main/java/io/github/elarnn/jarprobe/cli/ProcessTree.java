/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * A launched process together with all its descendants (stage 12): the program under inspection may launch
 * its second stage in a new JVM and exit itself, so the whole tree has to be awaited, not just the root.
 *
 * Descendants are remembered as waiting goes on: once the root has finished, the OS stops showing the
 * parent-child link. In addition, descendant pids are taken from the agent's events.
 */
final class ProcessTree {

    private static final long POLL_MILLIS = 50;
    private static final long KILL_WAIT_SECONDS = 5;

    private final Process root;
    private final Map<Long, ProcessHandle> known = new LinkedHashMap<>();

    ProcessTree(Process root) {
        this.root = root;
    }

    /**
     * Waits until the root and all child JVMs finish, but no longer than timeout.
     *
     * @param eventPids pids of processes the agent reported (called at every step after the root has finished)
     * @return true if time ran out before the whole tree finished
     */
    boolean await(Duration timeout, Supplier<List<Long>> eventPids) throws InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (true) {
            refresh();
            boolean rootAlive = root.isAlive();
            if (!rootAlive) {
                for (long pid : eventPids.get()) {
                    if (pid != root.pid()) {
                        ProcessHandle.of(pid).ifPresent(handle -> known.putIfAbsent(handle.pid(), handle));
                    }
                }
            }
            if (!rootAlive && !javaDescendantAlive()) {
                return false;
            }
            long left = deadline - System.nanoTime();
            if (left <= 0) {
                return true;
            }
            long wait = Math.min(POLL_MILLIS, Math.max(1, TimeUnit.NANOSECONDS.toMillis(left)));
            if (rootAlive) {
                root.waitFor(wait, TimeUnit.MILLISECONDS);
            } else {
                Thread.sleep(wait);
            }
        }
    }

    /** Kills everything that is still alive: descendants first, then the root. */
    void killAll() throws InterruptedException {
        refresh();
        List<ProcessHandle> alive = new ArrayList<>(known.values());
        alive.forEach(ProcessHandle::destroyForcibly);
        root.destroyForcibly();
        root.waitFor(KILL_WAIT_SECONDS, TimeUnit.SECONDS);
    }

    /** Remembers the descendants started so far; for a caller that waits for something else than the end of the root. */
    void refresh() {
        root.descendants().forEach(handle -> known.putIfAbsent(handle.pid(), handle));
        for (ProcessHandle handle : new ArrayList<>(known.values())) {
            handle.descendants().forEach(child -> known.putIfAbsent(child.pid(), child));
        }
    }

    /** We wait only for JVMs (the agent runs in them): helper processes like conhost or powershell do not hold the tree. */
    private boolean javaDescendantAlive() {
        return known.values().stream().anyMatch(handle -> handle.isAlive() && isJava(handle));
    }

    private static boolean isJava(ProcessHandle handle) {
        String command = handle.info().command().orElse("");
        String name = Path.of(command.isEmpty() ? "?" : command).getFileName().toString().toLowerCase(Locale.ROOT);
        return name.equals("java") || name.equals("java.exe") || name.equals("javaw") || name.equals("javaw.exe");
    }
}
