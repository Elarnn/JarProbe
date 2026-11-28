/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli.loader.fixtures;

/** A server that does not read stdin and never finishes on its own - for testing forced stopping. */
public final class FakeHangingServer {

    private FakeHangingServer() {
    }

    public static void main(String[] args) throws InterruptedException {
        System.out.println("fake-hanging-server: ready");
        Thread.sleep(Long.MAX_VALUE);
    }
}
