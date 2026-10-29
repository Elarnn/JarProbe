package io.github.elarnn.jarprobe.agent;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class JarProbeAgentTest {

    @Test
    void noArgumentsMeansConsoleOnly() {
        assertNull(JarProbeAgent.parseOutput(null));
        assertNull(JarProbeAgent.parseOutput(" "));
    }

    @Test
    void outputPathMayContainEqualsAndSpaces() {
        assertEquals(Path.of("C:\\my dir\\a=b.jsonl"), JarProbeAgent.parseOutput("output=C:\\my dir\\a=b.jsonl"));
    }

    @Test
    void unknownArgumentIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> JarProbeAgent.parseOutput("ouput=events.jsonl"));
        assertThrows(IllegalArgumentException.class, () -> JarProbeAgent.parseOutput("output="));
    }
}
