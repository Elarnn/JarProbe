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
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Stage 17b: what a mod needs from the server, read from its metadata. */
class ModRequirementsTest {

    private static final Path SAMPLES_DIR = Path.of(System.getProperty("jarprobe.samplesDir"));

    @TempDir
    Path tempDir;

    @Test
    void fabricDependsOnMinecraftLoaderAndJava() throws IOException {
        Path jar = jar("fabric-mod.jar", Map.of("fabric.mod.json", """
                {"schemaVersion": 1, "id": "m", "version": "1",
                 "depends": {"minecraft": "~1.20.1", "fabricloader": ">=0.15", "java": ">=17", "fabric-api": "*"}}
                """));

        ModRequirements mod = ModRequirements.read(jar).orElseThrow();

        assertEquals(LoaderType.FABRIC, mod.loader());
        assertEquals("~1.20.1", mod.minecraft().text());
        assertTrue(mod.minecraft().allows(Version.of("1.20.4")));
        assertFalse(mod.minecraft().allows(Version.of("1.21")));
        assertFalse(mod.loaderVersion().allows(Version.of("0.14.25")));
        assertTrue(mod.java().allows(Version.of("21")));
        assertFalse(mod.java().allows(Version.of("16")));
    }

    @Test
    void aFabricArrayIsAnyOfItsVersions() throws IOException {
        Path jar = jar("fabric-mod.jar", Map.of("fabric.mod.json",
                "{\"depends\": {\"minecraft\": [\"1.20.1\", \"1.20.2\"]}}"));

        ModRequirements mod = ModRequirements.read(jar).orElseThrow();

        assertTrue(mod.minecraft().allows(Version.of("1.20.2")));
        assertFalse(mod.minecraft().allows(Version.of("1.20.3")));
        assertFalse(mod.loaderVersion().declared());
        assertEquals("не указана", mod.loaderVersion().describe());
    }

    @Test
    void forgeTakesOnlyRequiredDependencies() throws IOException {
        Path jar = jar("forge-mod.jar", Map.of("META-INF/mods.toml", """
                modLoader="javafml"
                loaderVersion="[47,)"
                [[mods]]
                modId="m"
                description='''
                versionRange="[1.0,)" is just text here
                '''
                [[dependencies.m]]
                    modId="forge"
                    mandatory=true
                    versionRange="[47.1,)"
                [[dependencies.m]]
                    modId="minecraft"
                    mandatory=true # the game itself
                    versionRange="[1.20.1,1.21)"
                [[dependencies.m]]
                    modId="jei"
                    mandatory=false
                    versionRange="[15,)"
                [[dependencies.m]]
                    modId="minecraft"
                    mandatory=false
                    versionRange="[1.20.4,)"
                """));

        ModRequirements mod = ModRequirements.read(jar).orElseThrow();

        assertEquals(LoaderType.FORGE, mod.loader());
        assertEquals("[1.20.1,1.21)", mod.minecraft().text(), "необязательная зависимость не должна учитываться");
        assertTrue(mod.minecraft().allows(Version.of("1.20.1")));
        assertEquals("[47.1,)", mod.loaderVersion().text(), "зависимость от forge точнее loaderVersion");
        assertFalse(mod.loaderVersion().allows(Version.of("47.0.35")));
        assertFalse(mod.java().declared());
    }

    @Test
    void forgeFallsBackToLoaderVersion() throws IOException {
        ModRequirements mod = ModRequirements.read(SAMPLES_DIR.resolve("forge-mod-sample.jar")).orElseThrow();

        assertEquals(LoaderType.FORGE, mod.loader());
        assertEquals("[47,)", mod.loaderVersion().text());
        assertFalse(mod.minecraft().declared());
    }

    @Test
    void neoForgeUsesItsOwnDependencyAndNotLoaderVersion() throws IOException {
        Path jar = jar("neo-mod.jar", Map.of("META-INF/neoforge.mods.toml", """
                modLoader="javafml"
                loaderVersion="[4,)"
                [[dependencies.m]]
                    modId="neoforge"
                    type="required"
                    versionRange="[21.1.0,)"
                [[dependencies.m]]
                    modId="minecraft"
                    type="required"
                    versionRange="[1.21.1,1.22)"
                [[dependencies.m]]
                    modId="sodium"
                    type="optional"
                    versionRange="[0.6,)"
                """));

        ModRequirements mod = ModRequirements.read(jar).orElseThrow();

        assertEquals(LoaderType.NEOFORGE, mod.loader());
        assertEquals("[21.1.0,)", mod.loaderVersion().text());
        assertEquals("[1.21.1,1.22)", mod.minecraft().text());
    }

    @Test
    void aModsTomlThatNeedsNeoForgeIsANeoForgeMod() throws IOException {
        // NeoForge for 1.20.1-1.20.4 still read META-INF/mods.toml.
        Path jar = jar("neo-old.jar", Map.of("META-INF/mods.toml", """
                modLoader="javafml"
                loaderVersion="[1,)"
                [[dependencies.m]]
                    modId="neoforge"
                    type="required"
                    versionRange="[20.4,)"
                """));

        assertEquals(Optional.of(LoaderType.NEOFORGE), ModLoaderDetector.detect(jar));
        ModRequirements mod = ModRequirements.read(jar).orElseThrow();
        assertEquals("[20.4,)", mod.loaderVersion().text());
    }

    @Test
    void anUnfilledPlaceholderIsDeclaredButDoesNotRestrict() throws IOException {
        Path jar = jar("forge-mod.jar", Map.of("META-INF/mods.toml", """
                [[dependencies.m]]
                    modId="minecraft"
                    mandatory=true
                    versionRange="${minecraft_version_range}"
                """));

        ModRequirements mod = ModRequirements.read(jar).orElseThrow();

        assertTrue(mod.minecraft().declared());
        assertNull(mod.minecraft().range());
        assertTrue(mod.minecraft().allows(Version.of("1.12.2")));
        assertTrue(mod.minecraft().describe().contains("не распознан"), mod.minecraft().describe());
    }

    @Test
    void theFileNameAndTheClassFilesAreOnlyHints() throws IOException {
        Map<String, Object> entries = new LinkedHashMap<>();
        entries.put("fabric.mod.json", "{\"depends\": {}}");
        // A class header: magic, minor 0, major 61 - Java 17; another one of Java 8.
        entries.put("a/Modern.class", new byte[] {(byte) 0xCA, (byte) 0xFE, (byte) 0xBA, (byte) 0xBE, 0, 0, 0, 61});
        entries.put("a/Old.class", new byte[] {(byte) 0xCA, (byte) 0xFE, (byte) 0xBA, (byte) 0xBE, 0, 0, 0, 52});
        Path jar = jar("coolmod-1.20.1-fabric-2.3.0.jar", entries);

        ModRequirements mod = ModRequirements.read(jar).orElseThrow();

        assertEquals("1.20.1", mod.fileMinecraft());
        assertEquals(17, mod.classJava());
        assertEquals(List.of("в имени файла упомянут Minecraft 1.20.1", "классы собраны для Java 17"), mod.hints());
        assertFalse(mod.minecraft().declared(), "подсказка не становится требованием");
    }

    @Test
    void aPlainJarHasNoRequirements() throws IOException {
        assertTrue(ModRequirements.read(SAMPLES_DIR.resolve("net-sample.jar")).isEmpty());
    }

    private Path jar(String name, Map<String, ?> entries) throws IOException {
        Path jar = tempDir.resolve(name);
        try (OutputStream file = Files.newOutputStream(jar); ZipOutputStream zip = new ZipOutputStream(file)) {
            for (Map.Entry<String, ?> entry : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue() instanceof byte[] bytes
                        ? bytes
                        : entry.getValue().toString().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        return jar;
    }
}
