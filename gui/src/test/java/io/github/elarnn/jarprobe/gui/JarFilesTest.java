/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.gui;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JarFilesTest {

    @TempDir
    Path dir;

    private File file(String name) throws IOException {
        return Files.createFile(dir.resolve(name)).toFile();
    }

    @Test
    void picksFirstJarIgnoringCase() throws IOException {
        File notes = file("notes.txt");
        File jar = file("Mod.JAR");
        File other = file("other.jar");

        assertEquals(jar.toPath(), JarFiles.pick(List.of(notes, jar, other)).orElseThrow());
    }

    @Test
    void skipsDirectoriesNamedLikeJars() throws IOException {
        File folder = Files.createDirectory(dir.resolve("folder.jar")).toFile();

        assertTrue(JarFiles.pick(List.of(folder)).isEmpty());
    }

    @Test
    void emptyWhenNoJar() throws IOException {
        assertTrue(JarFiles.pick(List.of(file("a.zip"), file("b.class"))).isEmpty());
        assertTrue(JarFiles.pick(List.of()).isEmpty());
    }
}
