/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.samples.net;

import java.io.IOException;
import java.io.OutputStream;
import java.net.Socket;

/**
 * A synthetic sample: connects to localhost:8080 and sends a short string.
 * If the port is closed, the error is caught and the program finishes successfully.
 */
public final class NetSample {

    private NetSample() {
    }

    public static void main(String[] args) {
        try (Socket socket = new Socket("localhost", 8080)) {
            OutputStream out = socket.getOutputStream();
            out.write("ping".getBytes());
            out.flush();
            System.out.println("net-sample: sent data to localhost:8080");
        } catch (IOException e) {
            System.out.println("net-sample: connection to localhost:8080 failed (" + e.getMessage() + ")");
        }
    }
}
