/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.staticanalysis.fixtures;

import java.io.IOException;
import java.net.ServerSocket;

/**
 * Fixture for the dead-drop rules: a fake address of the "next stage" and a lock on a localhost port.
 * The addresses are made up and nothing is ever opened - the fixture is never executed.
 */
public class FakeDropHosts {

    String stageAddress() {
        return "https://jarprobe-fake-paste.invalid/raw/0000";
    }

    String ordinaryAddress() {
        return "http://localhost:8080/jarprobe-fake-plain";
    }

    String packageName() {
        return "io.github.elarnn.jarprobe.samples.paste";
    }

    ServerSocket singleInstanceLock() throws IOException {
        ServerSocket lock = new ServerSocket();
        lock.bind(new java.net.InetSocketAddress("127.0.0.1", 48711));
        return lock;
    }

    ServerSocket publicServer() throws IOException {
        return new ServerSocket(48712);
    }
}
