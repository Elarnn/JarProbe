/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.samples.eventmod;

import java.io.IOException;
import java.io.OutputStream;
import java.net.Socket;

/**
 * A synthetic mod sample with code in an event handler (stage 8). onPlayerJoin stands in place of the
 * Fabric player-join handler: on an ordinary run nobody calls it (no players and no server),
 * so the connection to localhost does not happen. A forced call
 * (simulating the event) makes it fire. Network - localhost only.
 */
public final class EventModSample {

    public static void main(String[] args) {
        new EventModSample().onInitialize();
    }

    /** Mod initialization: in real Fabric a handler is registered here; nothing suspicious. */
    public void onInitialize() {
        System.out.println("event-mod-sample: initialized, join handler registered");
    }

    /** Player-join handler - called by the event bus, not from the mod code. */
    public void onPlayerJoin(Object player) {
        try (Socket socket = new Socket("localhost", 8080)) {
            OutputStream out = socket.getOutputStream();
            out.write("ping".getBytes());
            out.flush();
            System.out.println("event-mod-sample: join handler sent data to localhost:8080");
        } catch (IOException e) {
            System.out.println("event-mod-sample: join handler connection failed (" + e.getMessage() + ")");
        }
    }
}
