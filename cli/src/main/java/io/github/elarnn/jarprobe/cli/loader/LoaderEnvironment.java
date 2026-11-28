/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli.loader;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Optional;

/**
 * Running a mod inside its loader's environment (Fabric, Forge/NeoForge) - unlike
 * {@link io.github.elarnn.jarprobe.cli.DynamicRunner}, which runs the jar directly via
 * java -jar and does not suit mods: they have no Main-Class, the loader's server loads them.
 *
 * JarProbe does not download or install Minecraft/Fabric/Forge itself - the server template
 * (with an accepted eula.txt) is prepared by the user with the official installers. The implementation only
 * copies the ready folder, puts in the mod and the agent, and watches the launch.
 *
 * The lifecycle is called in this order:
 * {@link #prepareServerCopy()} → {@link #installMod} → {@link #configureAgent} → {@link #start()}
 * → {@link #awaitStartupOrTimeout} → {@link #stop()}.
 */
public interface LoaderEnvironment {

    /** Copies the server template into a temporary working folder and checks that it is the expected distribution. */
    void prepareServerCopy() throws IOException;

    /** Puts the mod into the mods/ folder of the working copy. */
    void installMod(Path modJar) throws IOException;

    /** Adds the agent to the JVM arguments of the launch. eventsFile is where the agent writes findings (JSON Lines). */
    default void configureAgent(Path agentJar, Path eventsFile) throws IOException {
        configureAgent(agentJar, eventsFile, null);
    }

    /** @param extraArgs more agent options after output=, comma-separated (for example hideVm=1); null - none */
    void configureAgent(Path agentJar, Path eventsFile, String extraArgs) throws IOException;

    /** Starts the server in the working copy. */
    void start() throws IOException;

    /**
     * Waits for a sign that the mod ran its initialization code (a finding appeared in eventsFile),
     * or that the process finished on its own, or for the timeout to expire.
     *
     * @return true if the load sign was received before the timeout and the process is still running
     */
    boolean awaitStartupOrTimeout(Duration timeout) throws InterruptedException;

    /** Stops the server: first with the normal command, forcibly if necessary. */
    void stop() throws InterruptedException;

    /** Working folder of the server copy: the agent writes findings and dumps here, output.log lives here. */
    Path workDir();

    /** Exit code of the process; empty if the process has not finished yet or was not started. */
    Optional<Integer> exitCode();
}
