/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli.loader;

import io.github.elarnn.jarprobe.core.Lang;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.Locale;
import java.util.Optional;
import java.util.jar.JarFile;
import java.util.jar.Manifest;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;

/**
 * A server folder prepared by the user with the official installer (stage 17): which loader it runs, for which
 * Minecraft and which loader version, and whether the Minecraft EULA is accepted in it. The folder is only read
 * here - it is never run or changed, a copy of it is.
 *
 * Where the versions come from, as the installers lay the files out:
 * Fabric - fabric-installer.jar writes fabric-server-launch.jar with a Class-Path of
 * libraries/net/fabricmc/fabric-loader/&lt;loader&gt;/... and libraries/net/fabricmc/intermediary/&lt;minecraft&gt;/...;
 * the single-file launcher from fabricmc.net is named fabric-server-mc.&lt;minecraft&gt;-loader.&lt;loader&gt;-launcher.&lt;v&gt;.jar.
 * Forge - run.bat/run.sh point to libraries/net/minecraftforge/forge/&lt;minecraft&gt;-&lt;forge&gt;/win_args.txt.
 * NeoForge - to libraries/net/neoforged/neoforge/&lt;neoforge&gt;/ (for 1.20.1 net/neoforged/forge/&lt;minecraft&gt;-&lt;v&gt;/),
 * Minecraft itself lies in libraries/net/minecraft/server/&lt;minecraft&gt;-&lt;timestamp&gt;/.
 * When nothing of that is there, the folder name &lt;loader&gt;-&lt;minecraft&gt;-&lt;loader version&gt; is the last resort.
 */
public final class ServerTemplate {

    static final String EULA = "eula.txt";

    private static final Pattern META_LAUNCHER =
            Pattern.compile("fabric-server-mc\\.(.+)-loader\\.(.+)-launcher\\.(.+)\\.jar", Pattern.CASE_INSENSITIVE);
    private static final Pattern FABRIC_LOADER_PATH = Pattern.compile("net/fabricmc/fabric-loader/([^/\\s]+)/");
    private static final Pattern INTERMEDIARY_PATH = Pattern.compile("net/fabricmc/intermediary/([^/\\s]+)/");
    private static final Pattern FORGE_PATH = Pattern.compile("net/minecraftforge/forge/([^/\\s]+)/");
    private static final Pattern NEOFORGE_PATH = Pattern.compile("net/neoforged/neoforge/([^/\\s]+)/");
    private static final Pattern NEOFORGE_LEGACY_PATH = Pattern.compile("net/neoforged/forge/([^/\\s]+)/");

    /**
     * What the template is.
     *
     * @param minecraft     null - could not be determined
     * @param loaderVersion null - could not be determined
     */
    public record Info(Path dir, LoaderType loader, Version minecraft, Version loaderVersion) {

        /** «Fabric 0.15.11 для Minecraft 1.20.1» - as the report names the template. */
        public String title() {
            return loader.title() + (loaderVersion == null ? "" : " " + loaderVersion)
                    + (minecraft == null ? Lang.t(" (Minecraft version unknown)", " (версия Minecraft не определена)")
                    : Lang.t(" for Minecraft ", " для Minecraft ") + minecraft);
        }
    }

    private ServerTemplate() {
    }

    /**
     * Loader of the server in the folder. Fabric is recognized by its launcher jar, Forge and NeoForge by
     * their libraries: the installer puts them into libraries/net/minecraftforge or libraries/net/neoforged, and the
     * run script refers to them by the same path.
     */
    public static Optional<LoaderType> detect(Path dir) throws IOException {
        if (fabricLauncher(dir).isPresent()) {
            return Optional.of(LoaderType.FABRIC);
        }
        String scripts = scripts(dir);
        if (Files.isDirectory(dir.resolve("libraries/net/neoforged")) || scripts.contains("net/neoforged")) {
            return Optional.of(LoaderType.NEOFORGE);
        }
        if (Files.isDirectory(dir.resolve("libraries/net/minecraftforge")) || scripts.contains("net/minecraftforge")) {
            return Optional.of(LoaderType.FORGE);
        }
        return Optional.empty();
    }

    /** The loader and its versions; empty if the folder is not a prepared server. */
    public static Optional<Info> describe(Path dir) throws IOException {
        Optional<LoaderType> loader = detect(dir);
        if (loader.isEmpty()) {
            return Optional.empty();
        }
        String[] found = switch (loader.get()) {
            case FABRIC -> fabricVersions(dir);
            case FORGE -> forgeVersions(dir);
            case NEOFORGE -> neoForgeVersions(dir);
        };
        String minecraft = found[0];
        String loaderVersion = found[1];
        if (minecraft == null || loaderVersion == null) {
            String[] byName = byFolderName(dir, loader.get());
            minecraft = minecraft == null ? byName[0] : minecraft;
            loaderVersion = loaderVersion == null ? byName[1] : loaderVersion;
        }
        return Optional.of(new Info(dir, loader.get(),
                Version.parse(minecraft).orElse(null), Version.parse(loaderVersion).orElse(null)));
    }

    /**
     * The jar that starts a Fabric server: fabric-server-launch.jar of the installer or the single-file launcher
     * fabric-server-mc.&lt;minecraft&gt;-loader.&lt;loader&gt;-launcher.&lt;v&gt;.jar.
     */
    static Optional<Path> fabricLauncher(Path dir) throws IOException {
        if (Files.isRegularFile(dir.resolve(FabricEnvironment.LAUNCHER_JAR))) {
            return Optional.of(dir.resolve(FabricEnvironment.LAUNCHER_JAR));
        }
        if (!Files.isDirectory(dir)) {
            return Optional.empty();
        }
        try (Stream<Path> files = Files.list(dir)) {
            return files.filter(Files::isRegularFile)
                    .filter(file -> META_LAUNCHER.matcher(file.getFileName().toString()).matches())
                    .sorted()
                    .findFirst();
        }
    }

    /** The user accepted the EULA in the template (eula=true): JarProbe never accepts it on their behalf. */
    public static boolean eulaAccepted(Path dir) throws IOException {
        for (String line : read(dir.resolve(EULA)).split("\\R")) {
            String setting = line.strip().replace(" ", "").toLowerCase(Locale.ROOT);
            if (setting.equals("eula=true")) {
                return true;
            }
        }
        return false;
    }

    private static String[] fabricVersions(Path dir) throws IOException {
        String minecraft = null;
        String loader = null;
        Path launcher = fabricLauncher(dir).orElseThrow();
        Matcher name = META_LAUNCHER.matcher(launcher.getFileName().toString());
        if (name.matches()) {
            minecraft = name.group(1);
            loader = name.group(2);
        } else {
            String classPath = manifestClassPath(launcher);
            minecraft = first(INTERMEDIARY_PATH, classPath);
            loader = first(FABRIC_LOADER_PATH, classPath);
        }
        if (loader == null) {
            loader = newestChild(dir.resolve("libraries/net/fabricmc/fabric-loader"));
        }
        if (minecraft == null) {
            minecraft = newestChild(dir.resolve("libraries/net/fabricmc/intermediary"));
        }
        if (minecraft == null) {
            minecraft = vanillaVersion(dir.resolve("server.jar"));
        }
        return new String[] {minecraft, loader};
    }

    private static String[] forgeVersions(Path dir) throws IOException {
        String both = first(FORGE_PATH, scripts(dir));
        if (both == null) {
            both = newestChild(dir.resolve("libraries/net/minecraftforge/forge"));
        }
        String[] split = splitMinecraft(both);
        if (split[0] == null) {
            split[0] = minecraftLibrary(dir);
        }
        return split;
    }

    private static String[] neoForgeVersions(Path dir) throws IOException {
        String scripts = scripts(dir);
        String neoForge = first(NEOFORGE_PATH, scripts);
        if (neoForge == null) {
            neoForge = newestChild(dir.resolve("libraries/net/neoforged/neoforge"));
        }
        if (neoForge == null) {
            // NeoForge for 1.20.1 still had Forge's layout: net/neoforged/forge/1.20.1-47.1.106.
            String legacy = first(NEOFORGE_LEGACY_PATH, scripts);
            if (legacy == null) {
                legacy = newestChild(dir.resolve("libraries/net/neoforged/forge"));
            }
            String[] split = splitMinecraft(legacy);
            if (split[0] == null) {
                split[0] = minecraftLibrary(dir);
            }
            return split;
        }
        String minecraft = minecraftLibrary(dir);
        if (minecraft == null) {
            minecraft = minecraftOfNeoForge(neoForge);
        }
        return new String[] {minecraft, neoForge};
    }

    /** 1.20.1-47.2.0 into Minecraft 1.20.1 and loader 47.2.0. */
    private static String[] splitMinecraft(String both) {
        if (both == null) {
            return new String[] {null, null};
        }
        int dash = both.indexOf('-');
        return dash < 0 ? new String[] {null, both} : new String[] {both.substring(0, dash), both.substring(dash + 1)};
    }

    /** NeoForge numbers follow Minecraft: 20.4.x is 1.20.4, 21.0.x is 1.21; from 26 on they are the same number. */
    public static String minecraftOfNeoForge(String neoForge) {
        Optional<Version> parsed = Version.parse(neoForge);
        if (parsed.isEmpty()) {
            return null;
        }
        Version v = parsed.get();
        if (v.part(0) >= 26) {
            return v.part(0) + "." + v.part(1) + (v.part(2) == 0 ? "" : "." + v.part(2));
        }
        return "1." + v.part(0) + (v.part(1) == 0 ? "" : "." + v.part(1));
    }

    /** libraries/net/minecraft/server/1.20.1-20230612.114412: both Forge and NeoForge installers put it there. */
    private static String minecraftLibrary(Path dir) throws IOException {
        return splitMinecraft(newestChild(dir.resolve("libraries/net/minecraft/server")))[0];
    }

    /** id from version.json inside the vanilla server.jar (1.14 and newer). */
    private static String vanillaVersion(Path serverJar) {
        if (!Files.isRegularFile(serverJar)) {
            return null;
        }
        try (JarFile jar = new JarFile(serverJar.toFile())) {
            ZipEntry entry = jar.getEntry("version.json");
            if (entry == null) {
                return null;
            }
            try (InputStream in = jar.getInputStream(entry)) {
                String id = new ObjectMapper().readTree(in).path("id").asText(null);
                return id == null || id.isBlank() ? null : id;
            }
        } catch (IOException e) {
            return null;
        }
    }

    private static String manifestClassPath(Path jar) {
        try (JarFile file = new JarFile(jar.toFile())) {
            Manifest manifest = file.getManifest();
            String classPath = manifest == null ? null : manifest.getMainAttributes().getValue("Class-Path");
            return classPath == null ? "" : classPath.replace('\\', '/');
        } catch (IOException e) {
            return "";
        }
    }

    /** fabric-1.20.1-0.15.11, neoforge-1.21.1-21.1.77: only when the loader in the name is the detected one. */
    private static String[] byFolderName(Path dir, LoaderType loader) {
        Path name = dir.toAbsolutePath().normalize().getFileName();
        String text = name == null ? "" : name.toString().toLowerCase(Locale.ROOT);
        String prefix = loader.name().toLowerCase(Locale.ROOT) + "-";
        if (!text.startsWith(prefix)) {
            return new String[] {null, null};
        }
        String[] split = splitMinecraft(text.substring(prefix.length()));
        if (split[0] == null) {
            return new String[] {split[1], null};
        }
        return split;
    }

    /** The newest version among the subfolders: the installer may leave an older one after an update. */
    private static String newestChild(Path dir) throws IOException {
        if (!Files.isDirectory(dir)) {
            return null;
        }
        try (Stream<Path> children = Files.list(dir)) {
            return children.filter(Files::isDirectory)
                    .map(child -> child.getFileName().toString())
                    .max(Comparator.comparing((String child) -> Version.parse(splitMinecraft(child)[0] == null
                                    ? child : splitMinecraft(child)[0]).orElse(null),
                            Comparator.nullsFirst(Comparator.naturalOrder()))
                            .thenComparing(child -> Version.parse(splitMinecraft(child)[1]).orElse(null),
                                    Comparator.nullsFirst(Comparator.naturalOrder())))
                    .orElse(null);
        }
    }

    private static String first(Pattern pattern, String text) {
        Matcher matcher = pattern.matcher(text);
        return matcher.find() ? matcher.group(1) : null;
    }

    private static String scripts(Path dir) throws IOException {
        return (read(dir.resolve("run.bat")) + "\n" + read(dir.resolve("run.sh"))).replace('\\', '/');
    }

    private static String read(Path file) throws IOException {
        return Files.isRegularFile(file) ? Files.readString(file, StandardCharsets.ISO_8859_1) : "";
    }
}
