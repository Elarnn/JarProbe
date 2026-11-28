/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.samples.datebomb;

import java.io.IOException;
import java.io.OutputStream;
import java.net.Socket;
import java.time.Instant;

/**
 * A synthetic "sleeping" code sample (stage 8): connects to localhost:8080 only after
 * 2100-01-01. On an ordinary run the date has not come - the code is silent; the agent's
 * time shift makes it fire. Network - localhost only, like the other samples.
 */
public final class DateBombSample {

    // The trigger date. Read via System.currentTimeMillis(), which the agent shifts;
    // the threshold itself is computed from a constant (Instant.parse, not now()), so it is not shifted.
    private static final long TRIGGER_EPOCH_MILLI = Instant.parse("2100-01-01T00:00:00Z").toEpochMilli();

    private DateBombSample() {
    }

    public static void main(String[] args) {
        if (System.currentTimeMillis() < TRIGGER_EPOCH_MILLI) {
            System.out.println("date-bomb-sample: dormant, trigger date not reached");
            return;
        }
        try (Socket socket = new Socket("localhost", 8080)) {
            OutputStream out = socket.getOutputStream();
            out.write("ping".getBytes());
            out.flush();
            System.out.println("date-bomb-sample: triggered, sent data to localhost:8080");
        } catch (IOException e) {
            System.out.println("date-bomb-sample: triggered, connection failed (" + e.getMessage() + ")");
        }
    }
}
