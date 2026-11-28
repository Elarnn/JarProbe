/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli.loader.fixtures;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;

/**
 * A replacement for the official fabric-installer / forge-installer in the tests of the automatic install
 * (stage 17c): it takes the same command line and lays the folder out the same way, but downloads nothing -
 * instead of Minecraft it puts {@link FakeServer} in as the launcher jar.
 *
 * The test tells it what to do with two files next to the library:
 * fail-install.txt - end with code 1, as a broken download does;
 * empty-install.txt - end with code 0 and prepare nothing, as an installer of another kind would.
 */
public final class FakeInstaller {

    private FakeInstaller() {
    }

    public static void main(String[] args) throws Exception {
        List<String> command = List.of(args);
        boolean fabric = !command.isEmpty() && command.get(0).equals("server");
        Path dir = Path.of(value(command, fabric ? "-dir" : "--installServer"));
        // forge and neoforge get the versions the same way the real installers do: from the folder they are in.
        String[] byName = dir.getFileName().toString().replace(".jarprobe-install-", "").split("-");
        String loader = fabric ? "fabric" : byName[0];
        String minecraft = fabric ? value(command, "-mcversion") : byName[1];
        String loaderVersion = fabric ? value(command, "-loader") : byName[2];

        System.out.println("fake-installer: " + loader + " " + loaderVersion + " for Minecraft " + minecraft);
        System.out.println("Downloading libraries");
        // A real installer works for minutes; this pause is enough for the caller to see one line of the console.
        Thread.sleep(800);
        if (Files.exists(dir.getParent().resolve("fail-install.txt"))) {
            System.out.println("Could not download the server jar");
            System.exit(1);
        }
        if (Files.exists(dir.getParent().resolve("empty-install.txt"))) {
            System.out.println("Nothing to do");
            return;
        }

        switch (loader) {
            case "fabric" -> {
                Files.createDirectories(dir.resolve("libraries/net/fabricmc/intermediary/" + minecraft));
                Files.createDirectories(dir.resolve("libraries/net/fabricmc/fabric-loader/" + loaderVersion));
                writeServer(dir.resolve("fabric-server-launch.jar"));
            }
            case "neoforge" -> {
                Files.createDirectories(dir.resolve("libraries/net/neoforged/neoforge/" + loaderVersion));
                scripts(dir, "net/neoforged/neoforge/" + loaderVersion);
            }
            default -> {
                Files.createDirectories(dir.resolve("libraries/net/minecraftforge/forge/"
                        + minecraft + "-" + loaderVersion));
                scripts(dir, "net/minecraftforge/forge/" + minecraft + "-" + loaderVersion);
            }
        }
        System.out.println("Successfully installed " + loader + " server");
    }

    /** run.bat/run.sh + user_jvm_args.txt, as the installers of Forge and NeoForge 1.17+ write them. */
    private static void scripts(Path dir, String libraryPath) throws Exception {
        Files.createDirectories(dir.resolve("libraries/" + libraryPath));
        Files.writeString(dir.resolve("libraries/" + libraryPath + "/win_args.txt"),
                "-cp fake-server.jar" + System.lineSeparator(), StandardCharsets.UTF_8);
        writeServer(dir.resolve("fake-server.jar"));
        Files.writeString(dir.resolve("user_jvm_args.txt"), "# user_jvm_args.txt" + System.lineSeparator(),
                StandardCharsets.UTF_8);
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        Files.writeString(dir.resolve("run.bat"), "@echo off" + System.lineSeparator() + "\"" + java
                + "\" @user_jvm_args.txt -jar fake-server.jar %*" + System.lineSeparator(), StandardCharsets.UTF_8);
        Files.writeString(dir.resolve("run.sh"), "#!/bin/sh" + System.lineSeparator() + "\"" + java
                + "\" @user_jvm_args.txt -jar fake-server.jar \"$@\"" + System.lineSeparator(),
                StandardCharsets.UTF_8);
    }

    /**
     * The "server" the installer prepared: this very jar again, but started from {@link FakeServer}. There is no
     * real Minecraft in the project and nothing is downloaded from the network - the classes are already here.
     */
    private static void writeServer(Path jar) throws Exception {
        Path self = Path.of(FakeInstaller.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        Manifest manifest = new Manifest();
        manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        manifest.getMainAttributes().put(Attributes.Name.MAIN_CLASS, FakeServer.class.getName());
        try (JarFile source = new JarFile(self.toFile());
             OutputStream file = Files.newOutputStream(jar);
             JarOutputStream out = new JarOutputStream(file, manifest)) {
            for (JarEntry entry : source.stream().toList()) {
                if (entry.isDirectory() || entry.getName().equals(JarFile.MANIFEST_NAME)) {
                    continue;
                }
                out.putNextEntry(new JarEntry(entry.getName()));
                try (InputStream in = source.getInputStream(entry)) {
                    in.transferTo(out);
                }
                out.closeEntry();
            }
        }
    }

    private static String value(List<String> command, String flag) {
        int at = command.indexOf(flag);
        if (at < 0 || at + 1 >= command.size()) {
            throw new IllegalArgumentException("нет " + flag + " в " + command);
        }
        return command.get(at + 1);
    }
}
