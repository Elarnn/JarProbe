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
import java.util.List;
import java.util.jar.Attributes;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Stage 17b: the loader and versions of a template by its contents, and the choice from the library. The templates
 * are empty folders and stub files laid out the way the official installers lay them out; nothing is run here.
 */
class TemplateLibraryTest {

    @TempDir
    Path tempDir;

    @Test
    void fabricInstallerLauncherNamesItsVersionsInTheClassPath() throws IOException {
        Path dir = Files.createDirectories(tempDir.resolve("my-server"));
        Manifest manifest = new Manifest();
        manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        manifest.getMainAttributes().put(Attributes.Name.CLASS_PATH, "libraries/org/ow2/asm/asm/9.6/asm-9.6.jar "
                + "libraries/net/fabricmc/intermediary/1.20.1/intermediary-1.20.1.jar "
                + "libraries/net/fabricmc/fabric-loader/0.15.11/fabric-loader-0.15.11.jar");
        try (OutputStream file = Files.newOutputStream(dir.resolve("fabric-server-launch.jar"));
             JarOutputStream ignored = new JarOutputStream(file, manifest)) {
            // Only the manifest.
        }

        ServerTemplate.Info info = ServerTemplate.describe(dir).orElseThrow();

        assertEquals(LoaderType.FABRIC, info.loader());
        assertEquals(Version.of("1.20.1"), info.minecraft());
        assertEquals(Version.of("0.15.11"), info.loaderVersion());
        assertEquals("Fabric 0.15.11 для Minecraft 1.20.1", info.title());
    }

    @Test
    void fabricSingleFileLauncherNamesItsVersionsInTheFileName() throws IOException {
        Path dir = Files.createDirectories(tempDir.resolve("server"));
        Files.writeString(dir.resolve("fabric-server-mc.1.21.1-loader.0.16.9-launcher.1.0.1.jar"), "stub");

        ServerTemplate.Info info = ServerTemplate.describe(dir).orElseThrow();

        assertEquals(LoaderType.FABRIC, info.loader());
        assertEquals(Version.of("1.21.1"), info.minecraft());
        assertEquals(Version.of("0.16.9"), info.loaderVersion());
    }

    @Test
    void fabricMinecraftFromTheVanillaServerJar() throws IOException {
        Path dir = Files.createDirectories(tempDir.resolve("server"));
        Files.writeString(dir.resolve("fabric-server-launch.jar"), "stub");
        Files.createDirectories(dir.resolve("libraries/net/fabricmc/fabric-loader/0.16.5"));
        try (OutputStream file = Files.newOutputStream(dir.resolve("server.jar"));
             ZipOutputStream zip = new ZipOutputStream(file)) {
            zip.putNextEntry(new ZipEntry("version.json"));
            zip.write("{\"id\": \"1.21.1\", \"java_version\": 21}".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }

        ServerTemplate.Info info = ServerTemplate.describe(dir).orElseThrow();

        assertEquals(Version.of("1.21.1"), info.minecraft());
        assertEquals(Version.of("0.16.5"), info.loaderVersion());
    }

    @Test
    void forgeVersionsFromTheRunScript() throws IOException {
        Path dir = Files.createDirectories(tempDir.resolve("server"));
        Files.writeString(dir.resolve("run.bat"), "@echo off\r\n"
                + "java @user_jvm_args.txt @libraries/net/minecraftforge/forge/1.20.1-47.2.0/win_args.txt %*\r\n");

        ServerTemplate.Info info = ServerTemplate.describe(dir).orElseThrow();

        assertEquals(LoaderType.FORGE, info.loader());
        assertEquals(Version.of("1.20.1"), info.minecraft());
        assertEquals(Version.of("47.2.0"), info.loaderVersion());
    }

    @Test
    void neoForgeVersionsFromTheScriptAndTheMinecraftLibrary() throws IOException {
        Path dir = Files.createDirectories(tempDir.resolve("server"));
        Files.writeString(dir.resolve("run.sh"), "#!/usr/bin/env sh\n"
                + "java @user_jvm_args.txt @libraries/net/neoforged/neoforge/21.1.77/unix_args.txt \"$@\"\n");
        Files.createDirectories(dir.resolve("libraries/net/minecraft/server/1.21.1-20240808.144430"));

        ServerTemplate.Info info = ServerTemplate.describe(dir).orElseThrow();

        assertEquals(LoaderType.NEOFORGE, info.loader());
        assertEquals(Version.of("1.21.1"), info.minecraft());
        assertEquals(Version.of("21.1.77"), info.loaderVersion());
    }

    @Test
    void neoForgeMinecraftFollowsItsNumber() {
        assertEquals("1.20.4", ServerTemplate.minecraftOfNeoForge("20.4.80-beta"));
        assertEquals("1.21", ServerTemplate.minecraftOfNeoForge("21.0.167"));
        assertEquals("1.21.1", ServerTemplate.minecraftOfNeoForge("21.1.77"));
        assertEquals("26.1", ServerTemplate.minecraftOfNeoForge("26.1.0.12"));
    }

    @Test
    void theFolderNameIsTheLastResort() throws IOException {
        Path dir = Files.createDirectories(tempDir.resolve("neoforge-1.20.4-20.4.237"));
        Files.createDirectories(dir.resolve("libraries/net/neoforged"));

        ServerTemplate.Info info = ServerTemplate.describe(dir).orElseThrow();

        assertEquals(Version.of("1.20.4"), info.minecraft());
        assertEquals(Version.of("20.4.237"), info.loaderVersion());
    }

    @Test
    void aFolderNamedForAnotherLoaderGivesNoVersions() throws IOException {
        Path dir = Files.createDirectories(tempDir.resolve("forge-1.20.1-47.2.0"));
        Files.writeString(dir.resolve("fabric-server-launch.jar"), "stub");

        ServerTemplate.Info info = ServerTemplate.describe(dir).orElseThrow();

        assertEquals(LoaderType.FABRIC, info.loader());
        assertNull(info.minecraft());
        assertNull(info.loaderVersion());
    }

    @Test
    void theNewestFittingTemplateIsChosen() throws IOException {
        Path library = Files.createDirectories(tempDir.resolve("servers"));
        fabric(library, "fabric-1.20.1-0.15.11");
        fabric(library, "fabric-1.20.4-0.15.11");
        fabric(library, "fabric-1.20.4-0.16.5");
        fabric(library, "fabric-1.21.1-0.16.9");
        Files.createDirectories(library.resolve("forge-1.20.4-49.0.1/libraries/net/minecraftforge"));
        Files.createDirectories(library.resolve("notes"));
        ModRequirements mod = new ModRequirements(LoaderType.FABRIC, fabricRequirement(">=1.20 <1.21"),
                fabricRequirement(">=0.15"), ModRequirements.Requirement.NONE, null, null);

        List<ServerTemplate.Info> templates = TemplateLibrary.list(library);
        TemplateLibrary.Choice choice = TemplateLibrary.choose(library, templates, mod).orElseThrow();

        assertEquals(5, templates.size(), "папка без сервера — не шаблон");
        assertEquals("fabric-1.20.4-0.16.5", choice.template().dir().getFileName().toString());
        assertTrue(choice.reason().contains("подошло 3 из 4 шаблонов Fabric"), choice.reason());
        assertTrue(choice.reason().contains(">=1.20 <1.21"), choice.reason());
    }

    @Test
    void withoutAFittingTemplateTheMessageSaysWhatIsNeeded() throws IOException {
        Path library = Files.createDirectories(tempDir.resolve("servers"));
        fabric(library, "fabric-1.21.1-0.16.9");
        ModRequirements mod = new ModRequirements(LoaderType.FABRIC, fabricRequirement("1.20.1"),
                ModRequirements.Requirement.NONE, ModRequirements.Requirement.NONE, null, null);

        List<ServerTemplate.Info> templates = TemplateLibrary.list(library);

        assertTrue(TemplateLibrary.choose(library, templates, mod).isEmpty());
        String message = TemplateLibrary.missing(library, templates, mod);
        assertTrue(message.startsWith("Нужен Fabric для Minecraft 1.20.1, в библиотеке шаблонов"), message);
        assertTrue(message.contains("есть: Fabric 0.16.9 для Minecraft 1.21.1"), message);

        String absent = TemplateLibrary.missing(tempDir.resolve("nothing"), List.of(), mod);
        assertTrue(absent.contains("папки библиотеки нет"), absent);
    }

    @Test
    void theOfficialSitesAreFixed() {
        assertEquals("https://fabricmc.net/use/server/", LoaderType.FABRIC.officialSite());
        assertTrue(LoaderType.FORGE.officialSite().startsWith("https://files.minecraftforge.net/"));
        assertEquals("https://neoforged.net/", LoaderType.NEOFORGE.officialSite());
    }

    /** A Fabric server known only by its folder name. */
    private static void fabric(Path library, String name) throws IOException {
        Path dir = Files.createDirectories(library.resolve(name));
        Files.writeString(dir.resolve("fabric-server-launch.jar"), "stub");
    }

    private static ModRequirements.Requirement fabricRequirement(String spec) {
        return ModRequirements.Requirement.of(spec, VersionRange.fabric(List.of(spec)));
    }
}
