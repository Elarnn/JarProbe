/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli.loader;

import io.github.elarnn.jarprobe.cli.loader.fixtures.FakeHangingServer;
import io.github.elarnn.jarprobe.cli.loader.fixtures.FakeServer;
import io.github.elarnn.jarprobe.cli.loader.fixtures.TestJars;
import io.github.elarnn.jarprobe.core.Category;
import io.github.elarnn.jarprobe.core.Finding;
import io.github.elarnn.jarprobe.core.FindingJson;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Full lifecycle of FabricEnvironment against a fake "server" (see FakeServer) -
 * there is no real Fabric in the project, but for LoaderEnvironment only what it does
 * itself matters: copying the template, the place for the mod, the agent argument, launch, waiting, stopping.
 */
class FabricEnvironmentTest {

    private static final Path AGENT_JAR = Path.of(System.getProperty("jarprobe.agentJar"));
    private static final Path SAMPLES_DIR = Path.of(System.getProperty("jarprobe.samplesDir"));

    @TempDir
    Path tempDir;

    @Test
    void fullLifecycleCapturesModBehaviourAndStopsGracefully() throws Exception {
        Path template = Files.createDirectories(tempDir.resolve("template"));
        TestJars.writeRunnableJar(template.resolve(FabricEnvironment.LAUNCHER_JAR), FakeServer.class);
        Path events = tempDir.resolve("events.jsonl");

        FabricEnvironment env = new FabricEnvironment(template);
        env.prepareServerCopy();
        assertTrue(Files.isRegularFile(env.workDir().resolve(FabricEnvironment.LAUNCHER_JAR)));

        env.installMod(SAMPLES_DIR.resolve("fabric-mod-sample.jar"));
        assertTrue(Files.isRegularFile(env.workDir().resolve("mods/fabric-mod-sample.jar")));

        env.configureAgent(AGENT_JAR, events);
        env.start();

        assertTrue(env.awaitStartupOrTimeout(Duration.ofSeconds(20)), "не дождались находки от мода");
        // events.jsonl contains not only the mod's behavior but also how FakeServer loads it
        // (reading the jar, URLClassLoader.defineClass, reflective call of main) - the agent sees all of this.
        // The wait fires on the very first event (the loader reading the jar), while the mod's finding is written a bit later.
        List<Finding> findings = readFindings(events);
        for (int i = 0; i < 100 && findings.stream().noneMatch(f -> f.category() == Category.NETWORK); i++) {
            Thread.sleep(100);
            findings = readFindings(events);
        }
        Finding network = only(findings, Category.NETWORK);
        assertEquals("io.github.elarnn.jarprobe.samples.fabricmod.FabricModInit", network.className());
        assertEquals("onInitialize", network.methodName());

        env.stop();
        assertEquals(0, env.exitCode().orElseThrow());
    }

    @Test
    void stopKillsProcessThatIgnoresStdin() throws Exception {
        Path template = Files.createDirectories(tempDir.resolve("template"));
        TestJars.writeRunnableJar(template.resolve(FabricEnvironment.LAUNCHER_JAR), FakeHangingServer.class);
        Path events = tempDir.resolve("events.jsonl");

        FabricEnvironment env = new FabricEnvironment(template);
        env.prepareServerCopy();
        env.installMod(SAMPLES_DIR.resolve("fabric-mod-sample.jar"));
        env.configureAgent(AGENT_JAR, events);
        env.start();

        assertFalse(env.awaitStartupOrTimeout(Duration.ofSeconds(2)), "висящий сервер не должен считаться загруженным");

        env.stop();
        assertTrue(env.exitCode().isPresent(), "процесс должен быть принудительно остановлен");
    }

    @Test
    void missingLauncherJarIsRejected() throws IOException {
        Path template = Files.createDirectories(tempDir.resolve("empty-template"));

        FabricEnvironment env = new FabricEnvironment(template);

        IOException error = assertThrows(IOException.class, env::prepareServerCopy);
        assertTrue(error.getMessage().contains(FabricEnvironment.LAUNCHER_JAR), error.getMessage());
    }

    private static Finding only(List<Finding> findings, Category category) {
        List<Finding> matching = findings.stream().filter(f -> f.category() == category).toList();
        assertEquals(1, matching.size(), findings.toString());
        return matching.get(0);
    }

    private static List<Finding> readFindings(Path events) throws IOException {
        List<Finding> findings = new java.util.ArrayList<>();
        for (String line : Files.readAllLines(events)) {
            if (!line.isBlank()) {
                findings.add(FindingJson.fromJson(line));
            }
        }
        return findings;
    }
}
