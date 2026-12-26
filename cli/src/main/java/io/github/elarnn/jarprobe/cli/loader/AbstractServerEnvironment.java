/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli.loader;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/** Part shared by the Fabric and Forge/NeoForge environments: copying the template, the mod, waiting and stopping. */
abstract class AbstractServerEnvironment implements LoaderEnvironment {

    private static final Duration POLL_INTERVAL = Duration.ofMillis(200);
    private static final Duration GRACEFUL_STOP_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration FORCE_KILL_TIMEOUT = Duration.ofSeconds(5);

    private final Path serverTemplate;
    private final Path copyRoot;
    final Path javaHome;
    Path workDir;
    Path eventsFile;
    String agentArg;
    Process process;

    /**
     * @param copyRoot where to create the working copy; null - the system temp folder
     * @param javaHome the Java to run the server on; null - the one JarProbe runs on
     */
    AbstractServerEnvironment(Path serverTemplate, Path copyRoot, Path javaHome) {
        this.serverTemplate = serverTemplate;
        this.copyRoot = copyRoot;
        this.javaHome = javaHome;
    }

    @Override
    public void prepareServerCopy() throws IOException {
        workDir = copyRoot == null
                ? Files.createTempDirectory("jarprobe-server-")
                : Files.createTempDirectory(copyRoot, "jarprobe-server-");
        copyDirectory(serverTemplate, workDir);
        checkTemplate();
    }

    /** Checks that the copied template looks like the expected distribution and throws IOException with an explanation if not. */
    abstract void checkTemplate() throws IOException;

    @Override
    public void installMod(Path modJar) throws IOException {
        Path mods = Files.createDirectories(workDir.resolve("mods"));
        Files.copy(modJar, mods.resolve(modJar.getFileName().toString()), StandardCopyOption.REPLACE_EXISTING);
    }

    @Override
    public void configureAgent(Path agentJar, Path eventsFile, String extraArgs) throws IOException {
        this.eventsFile = eventsFile;
        this.agentArg = "-javaagent:" + agentJar.toAbsolutePath() + "=output=" + eventsFile.toAbsolutePath()
                + (extraArgs == null || extraArgs.isEmpty() ? "" : "," + extraArgs);
    }

    @Override
    public boolean awaitStartupOrTimeout(Duration timeout) throws InterruptedException {
        long deadlineNanos = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() < deadlineNanos) {
            if (hasEvents()) {
                return true;
            }
            if (!process.isAlive()) {
                // The process finished on its own without waiting for the mod's behavior - that is not a success.
                return false;
            }
            Thread.sleep(POLL_INTERVAL.toMillis());
        }
        return hasEvents();
    }

    private boolean hasEvents() throws InterruptedException {
        try {
            return Files.exists(eventsFile) && Files.size(eventsFile) > 0;
        } catch (IOException e) {
            return false;
        }
    }

    @Override
    public void stop() throws InterruptedException {
        if (process == null || !process.isAlive()) {
            return;
        }
        // Remembered before the stop: once the root has exited, the OS no longer shows its children.
        List<ProcessHandle> descendants = process.descendants().toList();
        try {
            // A Minecraft server (both Fabric and Forge/NeoForge) reads console commands from stdin.
            process.getOutputStream().write("stop\n".getBytes(StandardCharsets.UTF_8));
            process.getOutputStream().flush();
        } catch (IOException e) {
            // The process may have closed stdin itself - not critical, we stop it forcibly below anyway.
        }
        if (!process.waitFor(GRACEFUL_STOP_TIMEOUT.toSeconds(), TimeUnit.SECONDS)) {
            process.descendants().forEach(ProcessHandle::destroyForcibly);
            process.destroyForcibly();
            process.waitFor(FORCE_KILL_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
        }
        // A run script (cmd.exe /c run.bat) can exit while the java it started keeps living.
        descendants.stream().filter(ProcessHandle::isAlive).forEach(ProcessHandle::destroyForcibly);
    }

    @Override
    public Path workDir() {
        return workDir;
    }

    @Override
    public Optional<Integer> exitCode() {
        return process != null && !process.isAlive() ? Optional.of(process.exitValue()) : Optional.empty();
    }

    private static void copyDirectory(Path source, Path target) throws IOException {
        try (Stream<Path> paths = Files.walk(source)) {
            List<Path> all = paths.filter(path -> !path.startsWith(source.resolve(ServerDependencies.POOL))).toList();
            for (Path path : all) {
                Path dest = target.resolve(source.relativize(path).toString());
                if (Files.isDirectory(path)) {
                    Files.createDirectories(dest);
                } else {
                    Files.createDirectories(dest.getParent());
                    Files.copy(path, dest, StandardCopyOption.COPY_ATTRIBUTES);
                }
            }
        }
    }
}
