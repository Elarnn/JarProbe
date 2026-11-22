package io.github.elarnn.jarprobe.agent;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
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
    void childFlagIsParsedAndPassedOnToChildJvmsOnce() {
        assertFalse(JarProbeAgent.parseOptions("output=e.jsonl").child());
        assertTrue(JarProbeAgent.parseOptions("output=e.jsonl,child=1").child());

        Path jar = Path.of("C:\\tools\\agent.jar");
        String args = "output=e.jsonl,timeShift=1000,trigger=forced";
        JarProbeAgent.Options main = JarProbeAgent.parseOptions(args);
        String spec = JarProbeAgent.childAgentSpec(jar, args, main);
        assertEquals("-javaagent:" + jar + "=" + args + ",child=1", spec);

        // The child JVM passes on the same arguments; a second child=1 is not added.
        JarProbeAgent.Options child = JarProbeAgent.parseOptions(args + ",child=1");
        assertEquals(spec, JarProbeAgent.childAgentSpec(jar, args + ",child=1", child));
        assertEquals("-javaagent:" + jar + "=child=1", JarProbeAgent.childAgentSpec(jar, null, JarProbeAgent.parseOptions(null)));
        assertNull(JarProbeAgent.childAgentSpec(null, args, main));
    }

    @Test
    void hideVmIsOffByDefaultAndReachesChildJvms() {
        assertFalse(JarProbeAgent.parseOptions("output=e.jsonl").hideVm());
        assertTrue(JarProbeAgent.parseOptions("output=e.jsonl,hideVm=1").hideVm());
        assertTrue(JarProbeAgent.parseOptions("hideVm=true").hideVm());

        Path jar = Path.of("C:\\tools\\agent.jar");
        String args = "output=e.jsonl,hideVm=1";
        assertEquals("-javaagent:" + jar + "=" + args + ",child=1",
                JarProbeAgent.childAgentSpec(jar, args, JarProbeAgent.parseOptions(args)));
    }

    @Test
    void dumpsFolderIsOptionalAndReachesChildJvms() {
        assertNull(JarProbeAgent.parseOptions("output=e.jsonl").dumps());
        assertEquals(Path.of("C:\\Users\\Public\\jarprobe-run\\jarprobe-dumps"),
                JarProbeAgent.parseOptions("output=e.jsonl,dumps=C:\\Users\\Public\\jarprobe-run\\jarprobe-dumps")
                        .dumps());

        Path jar = Path.of("C:\\tools\\agent.jar");
        String args = "output=e.jsonl,dumps=d";
        assertEquals("-javaagent:" + jar + "=" + args + ",child=1",
                JarProbeAgent.childAgentSpec(jar, args, JarProbeAgent.parseOptions(args)));
    }

    @Test
    void unknownOrMalformedArgumentIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> JarProbeAgent.parseOptions("ouput=events.jsonl"));
        assertThrows(IllegalArgumentException.class, () -> JarProbeAgent.parseOptions("output="));
        assertThrows(IllegalArgumentException.class, () -> JarProbeAgent.parseOptions("timeShift=soon"));
    }
}
