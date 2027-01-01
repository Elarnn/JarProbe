/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli.loader;

import io.github.elarnn.jarprobe.cli.JavaExecutable;
import io.github.elarnn.jarprobe.core.Lang;

import java.io.IOException;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Launch via fabric-server-launch.jar - a file with this name is created by the official
 * fabric-installer.jar when installing in server mode - or via the single-file launcher from fabricmc.net
 * (fabric-server-mc.&lt;minecraft&gt;-loader.&lt;loader&gt;-launcher.&lt;v&gt;.jar).
 */
public final class FabricEnvironment extends AbstractServerEnvironment {

    static final String LAUNCHER_JAR = "fabric-server-launch.jar";

    public FabricEnvironment(Path serverTemplate) {
        this(serverTemplate, null);
    }

    /** @param copyRoot where to create the working copy of the template; null - the system temp folder */
    public FabricEnvironment(Path serverTemplate, Path copyRoot) {
        this(serverTemplate, copyRoot, null);
    }

    /** @param javaHome the Java to run the server on (stage 17b); null - the one JarProbe runs on */
    public FabricEnvironment(Path serverTemplate, Path copyRoot, Path javaHome) {
        super(serverTemplate, copyRoot, javaHome);
    }

    @Override
    void checkTemplate() throws IOException {
        if (ServerTemplate.fabricLauncher(workDir).isEmpty()) {
            throw new IOException(Lang.t("The server template has no " + LAUNCHER_JAR
                            + " - this is not a prepared Fabric server (java -jar fabric-installer.jar server is needed)",
                    "В шаблоне сервера нет " + LAUNCHER_JAR
                            + " — это не подготовленный Fabric-сервер (нужен java -jar fabric-installer.jar server)"));
        }
    }

    @Override
    public void start() throws IOException {
        String java = javaHome == null ? JavaExecutable.path() : JavaRuntimes.executable(javaHome).toString();
        String launcher = ServerTemplate.fabricLauncher(workDir).orElseThrow().getFileName().toString();
        ProcessBuilder command = new ProcessBuilder(java, agentArg, "-jar", launcher, "nogui");
        Path libraries = workDir.resolve("jarprobe-classpath.txt");
        if (Files.isRegularFile(libraries)) {
            var entries = Files.readAllLines(libraries);
            for (String entry : entries) {
                if (!entry.matches("libraries/[a-zA-Z0-9_+./-]+[.]jar") || entry.contains(".."))
                    throw new IOException("Invalid Fabric classpath");
            }
            command = new ProcessBuilder(java, agentArg, "-cp", String.join(File.pathSeparator, entries),
                    "net.fabricmc.loader.impl.launch.server.FabricServerLauncher", "nogui");
        }
        process = command
                .directory(workDir.toFile())
                .redirectErrorStream(true)
                .redirectOutput(workDir.resolve("output.log").toFile())
                .start();
    }
}
