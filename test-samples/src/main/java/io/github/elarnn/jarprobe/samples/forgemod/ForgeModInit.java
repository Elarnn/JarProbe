/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.samples.forgemod;

import net.minecraftforge.fml.common.Mod;

import java.io.IOException;
import java.io.OutputStream;
import java.net.Socket;

/**
 * A synthetic Forge mod sample: on initialization connects to localhost:8080 -
 * the same suspicious behavior as fabric-mod-sample, for comparing loaders.
 * @Mod is a stub (see net.minecraftforge.fml.common.Mod), needed for the static rule
 * ForgeEntryPointRule. Main-Class in the manifest is an entry point for the fake test launch of
 * LoaderEnvironment, not how Forge really works. See ForgeEnvironmentTest.
 */
@Mod("forgemodsample")
public final class ForgeModInit {

    public static void main(String[] args) {
        new ForgeModInit().onInitialize();
    }

    public void onInitialize() {
        try (Socket socket = new Socket("localhost", 8080)) {
            OutputStream out = socket.getOutputStream();
            out.write("ping".getBytes());
            out.flush();
            System.out.println("forge-mod-sample: sent data to localhost:8080");
        } catch (IOException e) {
            System.out.println("forge-mod-sample: connection to localhost:8080 failed (" + e.getMessage() + ")");
        }
    }
}
