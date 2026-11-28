/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli.fixtures;

import java.nio.file.Path;

/**
 * Without arguments launches its own jar in a second JVM and waits for it; with an argument it hangs.
 * Needed to check that the timeout and stopping also reach child JVMs.
 */
public final class SleepingRelauncher {

    private SleepingRelauncher() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length > 0) {
            Thread.sleep(Long.MAX_VALUE);
            return;
        }
        String jar = Path.of(SleepingRelauncher.class.getProtectionDomain().getCodeSource().getLocation().toURI())
                .toString();
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        new ProcessBuilder(java, "-jar", jar, "second").inheritIO().start().waitFor();
    }
}
