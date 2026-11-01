package io.github.elarnn.jarprobe.cli;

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
                throw new IOException("Нет встроенного агента " + RESOURCE + " — scanner.jar собран неправильно");
            }
            Files.copy(in, agent);
        }
        return agent;
    }
}
