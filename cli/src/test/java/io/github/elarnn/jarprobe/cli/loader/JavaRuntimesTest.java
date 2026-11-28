/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli.loader;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Stage 17b: which Java a server needs and which installation is taken. The installations are fake folders with a
 * release file and an empty bin/java: nothing is started.
 */
class JavaRuntimesTest {

    @TempDir
    Path tempDir;

    @Test
    void minecraftVersionsNeedTheirJava() {
        assertEquals("Java 25", JavaRuntimes.need(Version.of("26.1")).label());
        assertEquals(21, JavaRuntimes.need(Version.of("1.21.1")).min());
        assertEquals(21, JavaRuntimes.need(Version.of("1.20.5")).min());
        assertEquals(17, JavaRuntimes.need(Version.of("1.20.4")).min());
        assertEquals(17, JavaRuntimes.need(Version.of("1.18")).min());
        assertEquals(16, JavaRuntimes.need(Version.of("1.17.1")).min());
        JavaRuntimes.Need old = JavaRuntimes.need(Version.of("1.16.5"));
        assertEquals("Java 8 или 11", old.label());
        assertTrue(old.accepts(11));
        assertFalse(old.accepts(17));
        assertTrue(JavaRuntimes.need(Version.of("1.20.1")).accepts(21), "новее нужной Java тоже подходит");
    }

    @Test
    void theReleaseFileGivesTheMajorVersion() throws IOException {
        Path java8 = home("jdk8", "1.8.0_392");
        Path java17 = home("jdk-17", "17.0.6");
        Path java21 = home("jdk-21", "21");
        Path noExecutable = tempDir.resolve("broken");
        Files.createDirectories(noExecutable);
        Files.writeString(noExecutable.resolve("release"), "JAVA_VERSION=\"21.0.1\"\n");

        JavaRuntimes runtimes = new JavaRuntimes(List.of(java8, java17, java21, noExecutable, java17), null);

        assertEquals(List.of(8, 17, 21), runtimes.installs().stream().map(JavaRuntimes.Install::major).toList(),
                "папка без bin/java и повтор не считаются");
    }

    @Test
    void thePreferredJavaIsTakenFirst() throws IOException {
        Path java17 = home("jdk-17", "17.0.6");
        Path java21 = home("jdk-21", "21.0.5");
        Path java25 = home("jdk-25", "25");
        JavaRuntimes runtimes = new JavaRuntimes(List.of(java25, java21, java17), java25);

        assertEquals(java21, pick(runtimes, "1.21.1", null).orElseThrow().home());
        assertEquals(java17, pick(runtimes, "1.20.1", null).orElseThrow().home());
        assertEquals(java25, pick(runtimes, "26.1", null).orElseThrow().home());
    }

    @Test
    void withoutThePreferredOneTheCurrentAndThenTheOldestIsTaken() throws IOException {
        Path java21 = home("jdk-21", "21.0.5");
        Path java25 = home("jdk-25", "25");
        Path java23 = home("jdk-23", "23.0.1");

        assertEquals(java25, pick(new JavaRuntimes(List.of(java21, java23, java25), java25), "1.20.1", null)
                .orElseThrow().home());
        assertEquals(java21, pick(new JavaRuntimes(List.of(java25, java23, java21), null), "1.20.1", null)
                .orElseThrow().home());
    }

    @Test
    void theModsJavaRangeAndTheNeedMustBothHold() throws IOException {
        Path java17 = home("jdk-17", "17.0.6");
        Path java21 = home("jdk-21", "21.0.5");
        JavaRuntimes runtimes = new JavaRuntimes(List.of(java17, java21), null);

        assertEquals(java21, pick(runtimes, "1.20.1", VersionRange.fabric(List.of(">=21")).orElseThrow())
                .orElseThrow().home());
        assertTrue(pick(runtimes, "1.21.1", VersionRange.fabric(List.of("<21")).orElseThrow()).isEmpty());
        assertTrue(pick(new JavaRuntimes(List.of(java17), null), "1.21.1", null).isEmpty(), "Java 21 нет");
    }

    @Test
    void theCurrentJavaIsKnownByItsFolder() throws IOException {
        Path java17 = home("jdk-17", "17.0.6");
        Path java21 = home("jdk-21", "21.0.5");

        assertEquals(java21, new JavaRuntimes(List.of(java17, java21), java21).current().orElseThrow().home());
        assertTrue(new JavaRuntimes(List.of(java17), java21).current().isEmpty());
    }

    private static Optional<JavaRuntimes.Install> pick(JavaRuntimes runtimes, String minecraft, VersionRange allowed) {
        return runtimes.pick(JavaRuntimes.need(Version.of(minecraft)), allowed);
    }

    /** A fake installation: the release file the JDK ships with and an empty launcher. */
    private Path home(String name, String version) throws IOException {
        Path home = tempDir.resolve(name);
        Files.createDirectories(home.resolve("bin"));
        Files.writeString(home.resolve("release"), "IMPLEMENTOR=\"Test\"\nJAVA_VERSION=\"" + version + "\"\n");
        Files.writeString(JavaRuntimes.executable(home), "");
        return home;
    }
}
