/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.samples.exec;

import java.io.IOException;

/**
 * A synthetic sample: runs the harmless command `java -version`
 * through ProcessBuilder.start and through Runtime.exec.
 */
public final class ExecSample {

    private ExecSample() {
    }

    public static void main(String[] args) throws IOException, InterruptedException {
        Process viaBuilder = new ProcessBuilder("java", "-version").inheritIO().start();
        System.out.println("exec-sample: ProcessBuilder exit code " + viaBuilder.waitFor());

        Process viaRuntime = Runtime.getRuntime().exec(new String[]{"java", "-version"});
        System.out.println("exec-sample: Runtime.exec exit code " + viaRuntime.waitFor());
    }
}
