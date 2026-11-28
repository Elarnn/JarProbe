/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli.loader.fixtures;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * A server that dies at the start, like a real one with a broken mod or the wrong Java: it says why and exits with
 * code 1, never printing the ready line. By default the reason goes to the console; with crash-silent.txt next to it
 * the console stays empty and the reason goes only to logs/latest.log, the way some loaders do; with crash-mute.txt
 * it says nothing at all.
 */
public final class FakeCrashingServer {

    private FakeCrashingServer() {
    }

    public static void main(String[] args) throws IOException {
        String reason = "Incompatible mod set! Mod 'fake-mod' requires version >=9.9 of 'fake-dependency'";
        if (Files.exists(Path.of("crash-mute.txt"))) {
            System.exit(1);
        }
        if (Files.exists(Path.of("crash-silent.txt"))) {
            Files.createDirectories(Path.of("logs"));
            Files.writeString(Path.of("logs", "latest.log"), "[main/ERROR]: " + reason + System.lineSeparator(),
                    StandardCharsets.UTF_8);
        } else {
            System.out.println("[main/INFO]: Loading Minecraft");
            System.out.println("[main/ERROR]: " + reason);
        }
        System.exit(1);
    }
}
