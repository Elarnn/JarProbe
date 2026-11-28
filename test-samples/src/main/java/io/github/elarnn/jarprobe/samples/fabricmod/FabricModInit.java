/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.samples.fabricmod;

import java.io.IOException;
import java.io.OutputStream;
import java.net.Socket;

/**
 * A synthetic Fabric mod sample: on initialization connects to localhost:8080 -
 * the same suspicious behavior as forge-mod-sample, for comparing loaders.
 * Main-Class in the manifest is not how Fabric really works (the loader loads the mod via
 * fabric.mod.json), but an entry point for the fake test launch of LoaderEnvironment,
 * which cannot load mods the standard Fabric way. See FabricEnvironmentTest.
 */
public final class FabricModInit {

    private FabricModInit() {
    }

    public static void main(String[] args) {
        onInitialize();
    }

    public static void onInitialize() {
        try (Socket socket = new Socket("localhost", 8080)) {
            OutputStream out = socket.getOutputStream();
            out.write("ping".getBytes());
            out.flush();
            System.out.println("fabric-mod-sample: sent data to localhost:8080");
        } catch (IOException e) {
            System.out.println("fabric-mod-sample: connection to localhost:8080 failed (" + e.getMessage() + ")");
        }
    }
}
