/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli.loader;

import io.github.elarnn.jarprobe.cli.JavaExecutable;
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
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Full lifecycle of ForgeEnvironment against a fake run.bat + user_jvm_args.txt -
 * there is no real Forge in the project (see the note in FabricEnvironmentTest). It tests exactly the
 * mechanism of modern Forge/NeoForge: the agent is appended to user_jvm_args.txt rather than passed
 * directly on the command line, and launch goes through a run script, not java -jar.
 */
class ForgeEnvironmentTest {

    private static final Path AGENT_JAR = Path.of(System.getProperty("jarprobe.agentJar"));
    private static final Path SAMPLES_DIR = Path.of(System.getProperty("jarprobe.samplesDir"));
    private static final String FAKE_SERVER_JAR = "fake-forge-server.jar";

    @TempDir
    Path tempDir;

    @Test
    void fullLifecycleAddsAgentToUserJvmArgsAndCapturesModBehaviour() throws Exception {
        Path template = fakeTemplate();
        Path events = tempDir.resolve("events.jsonl");

        ForgeEnvironment env = new ForgeEnvironment(template);
        env.prepareServerCopy();
        assertTrue(Files.isRegularFile(env.workDir().resolve(isWindows() ? "run.bat" : "run.sh")));

        env.installMod(SAMPLES_DIR.resolve("forge-mod-sample.jar"));
        env.configureAgent(AGENT_JAR, events);

        // The path in user_jvm_args.txt is written with '/' (see ForgeEnvironment.configureAgent) - the @-file
        // of java swallows '\' as an escape character inside quotes, while Windows treats '/' the same as '\'.
        String userJvmArgs = Files.readString(env.workDir().resolve(ForgeEnvironment.USER_JVM_ARGS));
        assertTrue(userJvmArgs.contains("-javaagent:"), userJvmArgs);
        assertTrue(userJvmArgs.contains(events.toAbsolutePath().toString().replace('\\', '/')), userJvmArgs);

        env.start();
        try {
            assertTrue(env.awaitStartupOrTimeout(Duration.ofSeconds(20)), "не дождались находки от мода");
        } finally {
            // Startup can return on a loader event. FakeServer finishes the mod before processing "stop".
            env.stop();
        }
        assertEquals(0, env.exitCode().orElseThrow());

        List<Finding> findings = readFindings(events);
        Finding network = only(findings, Category.NETWORK);
        assertEquals("io.github.elarnn.jarprobe.samples.forgemod.ForgeModInit", network.className());
        assertEquals("onInitialize", network.methodName());
    }

    @Test
    void configuringAgentTwiceDoesNotDuplicateTheLine() throws Exception {
        Path template = fakeTemplate();
        ForgeEnvironment env = new ForgeEnvironment(template);
        env.prepareServerCopy();

        env.configureAgent(AGENT_JAR, tempDir.resolve("events.jsonl"));
        env.configureAgent(AGENT_JAR, tempDir.resolve("events.jsonl"));

        String userJvmArgs = Files.readString(env.workDir().resolve(ForgeEnvironment.USER_JVM_ARGS));
        assertEquals(1, userJvmArgs.split("-javaagent:", -1).length - 1, userJvmArgs);
    }

    @Test
    void thePauseOfRunBatDoesNotKeepADeadServerAlive() throws Exception {
        Path template = fakeTemplate();
        Files.writeString(template.resolve("run.bat"), "@echo off\r\necho %1\r\npause\r\n");
        Files.writeString(template.resolve("run.sh"), "echo $1\n");
        ForgeEnvironment env = new ForgeEnvironment(template);
        env.prepareServerCopy();
        env.configureAgent(AGENT_JAR, tempDir.resolve("events.jsonl"));

        env.start();
        long started = System.nanoTime();
        try {
            env.awaitStartupOrTimeout(Duration.ofSeconds(20));
            assertTrue(System.nanoTime() - started < Duration.ofSeconds(15).toNanos(), "ждали мёртвый сервер");
            assertEquals("nogui", Files.readString(env.workDir().resolve("output.log")).strip());
        } finally {
            env.stop();
        }
        assertTrue(Files.readString(template.resolve("run.bat")).contains("pause"));
    }

    @Test
    void missingUserJvmArgsIsRejectedAsOldForge() throws IOException {
        Path template = Files.createDirectories(tempDir.resolve("old-forge-template"));
        Files.writeString(template.resolve(isWindows() ? "run.bat" : "run.sh"), "echo no user_jvm_args.txt here");

        ForgeEnvironment env = new ForgeEnvironment(template);

        IOException error = assertThrows(IOException.class, env::prepareServerCopy);
        assertTrue(error.getMessage().contains(ForgeEnvironment.USER_JVM_ARGS), error.getMessage());
        assertTrue(error.getMessage().contains("1.12.2"), error.getMessage());
    }

    /** run.bat/run.sh + user_jvm_args.txt + fake-forge-server.jar, like a prepared Forge/NeoForge 1.17+. */
    private Path fakeTemplate() throws IOException {
        Path template = Files.createDirectories(tempDir.resolve("template"));
        TestJars.writeRunnableJar(template.resolve(FAKE_SERVER_JAR), FakeServer.class);
        Files.writeString(template.resolve(ForgeEnvironment.USER_JVM_ARGS),
                "# user_jvm_args.txt (тестовая фикстура JarProbe)" + System.lineSeparator());
        // Real Forge/NeoForge reads JVM arguments from user_jvm_args.txt via java's own @-file;
        // java is taken by the absolute path of the current JVM, not from PATH - the same as JavaExecutable for the agent.
        String java = JavaExecutable.path();
        Files.writeString(template.resolve("run.bat"),
                "@echo off" + System.lineSeparator() + "\"" + java + "\" @" + ForgeEnvironment.USER_JVM_ARGS
                        + " -jar " + FAKE_SERVER_JAR + " %*" + System.lineSeparator());
        Files.writeString(template.resolve("run.sh"),
                "#!/bin/sh" + System.lineSeparator() + "\"" + java + "\" @" + ForgeEnvironment.USER_JVM_ARGS
                        + " -jar " + FAKE_SERVER_JAR + " \"$@\"" + System.lineSeparator());
        return template;
    }

    private static boolean isWindows() {
        return System.getProperty("os.name").toLowerCase(java.util.Locale.ROOT).startsWith("windows");
    }

    private static Finding only(List<Finding> findings, Category category) {
        List<Finding> matching = findings.stream().filter(f -> f.category() == category).toList();
        assertEquals(1, matching.size(), findings.toString());
        return matching.get(0);
    }

    private static List<Finding> readFindings(Path events) throws IOException {
        List<Finding> findings = new ArrayList<>();
        for (String line : Files.readAllLines(events)) {
            if (!line.isBlank()) {
                findings.add(FindingJson.fromJson(line));
            }
        }
        return findings;
    }
}
