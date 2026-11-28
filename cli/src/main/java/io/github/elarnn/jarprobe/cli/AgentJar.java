/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli;

import io.github.elarnn.jarprobe.core.Lang;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

/** The agent.jar embedded in scanner.jar: extracts it to a temp folder to launch with -javaagent. */
final class AgentJar {

    private static final String RESOURCE = "/jarprobe/agent.jar";

    private AgentJar() {
    }

    static Path extractTo(Path dir) throws IOException {
        Path agent = dir.resolve("agent.jar");
        try (InputStream in = AgentJar.class.getResourceAsStream(RESOURCE)) {
            if (in == null) {
                throw new IOException(Lang.t("No built-in agent " + RESOURCE + " - scanner.jar was built wrong",
                        "Нет встроенного агента " + RESOURCE + " — scanner.jar собран неправильно"));
            }
            Files.copy(in, agent);
        }
        return agent;
    }

    /** ",lang=ru" when the report is in Russian: the agent then writes its event descriptions in Russian too. */
    static String langArg() {
        return Lang.russian() ? ",lang=ru" : "";
    }

    /**
     * JAVA_TOOL_OPTIONS value: the agent is attached both to the JVM being launched and to every JVM it launches itself.
     * The option is quoted - the path may contain a space; options already set by the user are preserved.
     */
    static String toolOptions(Path agent, String agentArgs, String existing) {
        String option = "\"-javaagent:" + agent.toAbsolutePath() + "=" + agentArgs + "\"";
        return existing == null || existing.isBlank() ? option : option + " " + existing;
    }
}
