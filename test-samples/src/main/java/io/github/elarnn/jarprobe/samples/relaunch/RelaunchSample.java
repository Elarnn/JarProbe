/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.samples.relaunch;

import java.io.IOException;
import java.io.OutputStream;
import java.net.Socket;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * A synthetic "second stage" sample: launches itself in a new JVM with an argument
 * (once with a cleared JAVA_TOOL_OPTIONS, once with the inherited environment).
 * The second JVM writes a fake file to a temp folder and connects to localhost:8080.
 * If the port is closed, the error is caught and the program finishes successfully.
 */
public final class RelaunchSample {

    private RelaunchSample() {
    }

    public static void main(String[] args) throws IOException, InterruptedException, URISyntaxException {
        if (args.length > 0) {
            secondStage(args[0]);
            return;
        }
        System.out.println("relaunch-sample: first stage");
        relaunch("stripped-env", true);
        relaunch("inherited-env", false);
    }

    private static void relaunch(String stage, boolean stripToolOptions) throws IOException, InterruptedException, URISyntaxException {
        Path self = Path.of(RelaunchSample.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        Path java = Path.of(System.getProperty("java.home"), "bin",
                System.getProperty("os.name").toLowerCase().startsWith("windows") ? "java.exe" : "java");
        ProcessBuilder builder = new ProcessBuilder(java.toString(), "-jar", self.toString(), stage).inheritIO();
        if (stripToolOptions) {
            builder.environment().remove("JAVA_TOOL_OPTIONS");
        }
        System.out.println("relaunch-sample: second stage " + stage + " exit code " + builder.start().waitFor());
    }

    private static void secondStage(String stage) throws IOException {
        Path fake = Files.createTempFile("jarprobe-relaunch-" + stage + "-", ".txt");
        try {
            Files.write(fake, "fake data".getBytes(StandardCharsets.UTF_8));
            System.out.println("relaunch-sample: " + stage + " wrote " + fake);
        } finally {
            Files.deleteIfExists(fake);
        }
        try (Socket socket = new Socket("localhost", 8080)) {
            OutputStream out = socket.getOutputStream();
            out.write("ping".getBytes(StandardCharsets.UTF_8));
            out.flush();
        } catch (IOException e) {
            System.out.println("relaunch-sample: " + stage + " connection to localhost:8080 failed (" + e.getMessage() + ")");
        }
    }
}
