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

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ModLoaderDetectorTest {

    private static final Path SAMPLES_DIR = Path.of(System.getProperty("jarprobe.samplesDir"));

    @TempDir
    Path tempDir;

    @Test
    void detectsFabricSample() throws IOException {
        assertEquals(Optional.of(LoaderType.FABRIC),
                ModLoaderDetector.detect(SAMPLES_DIR.resolve("fabric-mod-sample.jar")));
    }

    @Test
    void detectsForgeSample() throws IOException {
        assertEquals(Optional.of(LoaderType.FORGE),
                ModLoaderDetector.detect(SAMPLES_DIR.resolve("forge-mod-sample.jar")));
    }

    @Test
    void detectsNeoForgeByItsOwnMetadataFile() throws IOException {
        Path jar = tempDir.resolve("neoforge-sample.jar");
        writeJarWithEntry(jar, "META-INF/neoforge.mods.toml", "modLoader=\"javafml\"");

        assertEquals(Optional.of(LoaderType.NEOFORGE), ModLoaderDetector.detect(jar));
    }

    @Test
    void plainJarWithoutModMetadataIsNotDetected() throws IOException {
        assertTrue(ModLoaderDetector.detect(SAMPLES_DIR.resolve("net-sample.jar")).isEmpty());
    }

    @Test
    void describeNamesLoaderOrPlugin() throws IOException {
        assertEquals(Optional.of("Fabric"), ModLoaderDetector.describe(SAMPLES_DIR.resolve("fabric-mod-sample.jar")));
        assertEquals(Optional.of("Forge"), ModLoaderDetector.describe(SAMPLES_DIR.resolve("forge-mod-sample.jar")));

        Path neoForge = tempDir.resolve("neoforge-sample.jar");
        writeJarWithEntry(neoForge, "META-INF/neoforge.mods.toml", "modLoader=\"javafml\"");
        assertEquals(Optional.of("NeoForge"), ModLoaderDetector.describe(neoForge));

        Path plugin = tempDir.resolve("plugin.jar");
        writeJarWithEntry(plugin, "plugin.yml", "name: Quiet");
        assertEquals(Optional.of("плагин (plugin.yml)"), ModLoaderDetector.describe(plugin));

        assertTrue(ModLoaderDetector.describe(SAMPLES_DIR.resolve("net-sample.jar")).isEmpty());
    }

    private static void writeJarWithEntry(Path jar, String entryName, String content) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry(entryName));
            zip.write(content.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        Files.write(jar, bytes.toByteArray());
    }
}
