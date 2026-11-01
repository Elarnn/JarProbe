package io.github.elarnn.jarprobe.agent;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class JarProbeAgentTest {

    @Test
    void noArgumentsMeansConsoleOnly() {
        assertNull(JarProbeAgent.parseOptions(null).output());
        assertEquals(0, JarProbeAgent.parseOptions(" ").timeShiftMillis());
    }

    @Test
    void outputPathMayContainEqualsAndSpaces() {
        JarProbeAgent.Options options = JarProbeAgent.parseOptions("output=C:\\my dir\\a=b.jsonl");

        assertEquals(Path.of("C:\\my dir\\a=b.jsonl"), options.output());
        assertEquals(0, options.timeShiftMillis());
    }

    @Test
    void outputAndTimeShiftTogether() {
        JarProbeAgent.Options options = JarProbeAgent.parseOptions("output=events.jsonl,timeShift=86400000");

        assertEquals(Path.of("events.jsonl"), options.output());
        assertEquals(86_400_000L, options.timeShiftMillis());
    }

    @Test
    void unknownOrMalformedArgumentIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> JarProbeAgent.parseOptions("ouput=events.jsonl"));
        assertThrows(IllegalArgumentException.class, () -> JarProbeAgent.parseOptions("output="));
        assertThrows(IllegalArgumentException.class, () -> JarProbeAgent.parseOptions("timeShift=soon"));
    }
}
