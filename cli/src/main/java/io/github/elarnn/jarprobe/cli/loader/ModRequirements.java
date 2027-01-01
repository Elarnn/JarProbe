/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli.loader;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.elarnn.jarprobe.core.Lang;
import io.github.elarnn.jarprobe.staticanalysis.Toml;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * What a mod needs from the server, by its own metadata (stage 17b): Fabric - depends on minecraft, fabricloader and
 * java in fabric.mod.json; Forge/NeoForge - the required dependencies on minecraft and forge/neoforge in mods.toml or
 * neoforge.mods.toml, and loaderVersion for Forge. The Minecraft version in the file name and the Java the classes
 * were compiled for are only hints: they rule no server out, they only tell which of the fitting ones is closer.
 *
 * @param fileMinecraft the Minecraft version the file name mentions (jei-1.20.1-forge.jar); null - none
 * @param classJava     the newest Java the classes were compiled for; null - no classes
 */
public record ModRequirements(LoaderType loader, Requirement minecraft, Requirement loaderVersion, Requirement java,
                              String fileMinecraft, Integer classJava) {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Pattern FILE_MINECRAFT = Pattern.compile("(?<![\\d.])1\\.(1[2-9]|[2-9]\\d)(\\.\\d{1,2})?(?![\\d])");

    /**
     * A requirement as written: text null - the mod does not declare it; range null with text - the text could
     * not be read, and the requirement does not restrict anything.
     */
    public record Requirement(String text, VersionRange range) {

        static final Requirement NONE = new Requirement(null, null);

        static Requirement of(String text, Optional<VersionRange> range) {
            return new Requirement(text, range.orElse(null));
        }

        public boolean declared() {
            return text != null;
        }

        /** An unknown version on either side is no reason to refuse: only a known mismatch is. */
        public boolean allows(Version version) {
            return range == null || version == null || range.matches(version);
        }

        boolean hasFloor() {
            return range != null && range.hasFloor();
        }

        boolean hasCeiling() {
            return range != null && range.hasCeiling();
        }

        /** For the report: the range, a note that it was not understood, or that there is none. */
        public String describe() {
            if (text == null) {
                return Lang.t("not given", "не указана");
            }
            return range == null ? Lang.t("\"" + text + "\" (not understood, ignored)", "«" + text + "» (не распознан, не учитывается)") : text;
        }

        Requirement and(Requirement other) {
            if (!other.declared()) {
                return this;
            }
            if (!declared()) {
                return other;
            }
            VersionRange both = range == null ? other.range : other.range == null ? range : range.and(other.range);
            return new Requirement(text + Lang.t(" and ", " и ") + other.text, both);
        }
    }

    /** Empty if the jar is not a Fabric, Forge or NeoForge mod. */
    public static Optional<ModRequirements> read(Path jar) throws IOException {
        Optional<LoaderType> loader = ModLoaderDetector.detect(jar);
        if (loader.isEmpty()) {
            return Optional.empty();
        }
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            ModRequirements declared = loader.get() == LoaderType.FABRIC
                    ? fabric(zip)
                    : forge(zip, loader.get());
            return Optional.of(new ModRequirements(declared.loader, declared.minecraft, declared.loaderVersion,
                    declared.java, fileMinecraft(jar), classJava(zip)));
        }
    }

    /**
     * Fitting Minecraft versions, the one the mod was most likely made for first. Few mods name the newest version they
     * run on, and the next Minecraft breaks them. The version in the file name goes first, then the oldest one the mod
     * names when it names no newest; otherwise the newest fitting one.
     */
    public Comparator<Version> closest() {
        Version hint = Version.parse(fileMinecraft).orElse(null);
        boolean loaderCounts = loader != LoaderType.FABRIC;
        boolean bounded = minecraft.hasCeiling() || loaderCounts && loaderVersion.hasCeiling();
        boolean oldest = !bounded && (minecraft.hasFloor() || loaderCounts && loaderVersion.hasFloor());
        return Comparator.comparing((Version version) -> !version.equals(hint))
                .thenComparing(version -> classJava != null && JavaRuntimes.need(version).preferred() < classJava)
                .thenComparing(oldest ? Comparator.<Version>naturalOrder() : Comparator.<Version>reverseOrder());
    }

    /** The hints for the report, when there are any. */
    public List<String> hints() {
        List<String> hints = new ArrayList<>();
        if (fileMinecraft != null) {
            hints.add(Lang.t("the file name mentions Minecraft ", "в имени файла упомянут Minecraft ") + fileMinecraft);
        }
        if (classJava != null) {
            hints.add(Lang.t("the classes are built for Java ", "классы собраны для Java ") + classJava);
        }
        return hints;
    }

    private static ModRequirements fabric(ZipFile zip) throws IOException {
        JsonNode depends;
        try {
            depends = JSON.readTree(text(zip, "fabric.mod.json")).path("depends");
        } catch (IOException e) {
            // Broken JSON: the mod does not say anything we could rely on.
            depends = JSON.missingNode();
        }
        return new ModRequirements(LoaderType.FABRIC, fabricDependency(depends.get("minecraft")),
                fabricDependency(depends.get("fabricloader")), fabricDependency(depends.get("java")), null, null);
    }

    static Requirement fabricDependency(JsonNode value) {
        if (value == null || value.isNull()) {
            return Requirement.NONE;
        }
        List<String> specs = new ArrayList<>();
        if (value.isArray()) {
            value.forEach(item -> specs.add(item.asText()));
        } else {
            specs.add(value.asText());
        }
        return Requirement.of(String.join(Lang.t(" or ", " или "), specs), VersionRange.fabric(specs));
    }

    private static ModRequirements forge(ZipFile zip, LoaderType loader) throws IOException {
        String name = zip.getEntry("META-INF/neoforge.mods.toml") != null
                ? "META-INF/neoforge.mods.toml"
                : "META-INF/mods.toml";
        Toml toml = Toml.parse(text(zip, name));
        String loaderId = loader == LoaderType.NEOFORGE ? "neoforge" : "forge";
        Requirement minecraft = Requirement.NONE;
        Requirement loaderRange = Requirement.NONE;
        for (Map<String, String> dependency : dependencies(toml)) {
            if (!required(dependency) || "CLIENT".equalsIgnoreCase(dependency.get("side"))) {
                continue;
            }
            String modId = dependency.getOrDefault("modId", "").toLowerCase(Locale.ROOT);
            String range = dependency.get("versionRange");
            if (range == null) {
                continue;
            }
            Requirement requirement = Requirement.of(range, VersionRange.maven(range));
            if (modId.equals("minecraft")) {
                minecraft = minecraft.and(requirement);
            } else if (modId.equals(loaderId)) {
                loaderRange = loaderRange.and(requirement);
            }
        }
        // loaderVersion is the version of the language loader (javafml). In Forge its major is the Forge major,
        // in NeoForge it is not related to the NeoForge version at all.
        String loaderVersion = toml.root().get("loaderVersion");
        if (!loaderRange.declared() && loader == LoaderType.FORGE && loaderVersion != null) {
            loaderRange = Requirement.of(loaderVersion, VersionRange.maven(loaderVersion));
        }
        return new ModRequirements(loader, minecraft, loaderRange, Requirement.NONE, null, null);
    }

    /** All [[dependencies.<modId>]] tables of the file. */
    static List<Map<String, String>> dependencies(Toml toml) {
        List<Map<String, String>> all = new ArrayList<>();
        toml.arrays().forEach((name, tables) -> {
            if (name.startsWith("dependencies.")) {
                all.addAll(tables);
            }
        });
        return all;
    }

    /** Forge writes mandatory=true, NeoForge type="required"; without either the dependency is required. */
    static boolean required(Map<String, String> dependency) {
        String type = dependency.get("type");
        String mandatory = dependency.get("mandatory");
        if (type != null) {
            return type.equalsIgnoreCase("required");
        }
        return mandatory == null || mandatory.equalsIgnoreCase("true");
    }

    private static String fileMinecraft(Path jar) {
        Matcher matcher = FILE_MINECRAFT.matcher(jar.getFileName().toString());
        return matcher.find() ? matcher.group() : null;
    }

    /** Java of the newest class file: major 61 is Java 17, 65 is Java 21. Multi-release variants are skipped. */
    private static Integer classJava(ZipFile zip) {
        int newest = 0;
        Enumeration<? extends ZipEntry> entries = zip.entries();
        while (entries.hasMoreElements()) {
            ZipEntry entry = entries.nextElement();
            if (entry.isDirectory() || !entry.getName().endsWith(".class")
                    || entry.getName().startsWith("META-INF/")) {
                continue;
            }
            try (InputStream in = zip.getInputStream(entry)) {
                byte[] header = in.readNBytes(8);
                if (header.length == 8 && (header[0] & 0xFF) == 0xCA && (header[1] & 0xFF) == 0xFE
                        && (header[2] & 0xFF) == 0xBA && (header[3] & 0xFF) == 0xBE) {
                    newest = Math.max(newest, ((header[6] & 0xFF) << 8) | (header[7] & 0xFF));
                }
            } catch (IOException e) {
                // A broken entry says nothing about the Java version.
            }
        }
        return newest >= 45 ? newest - 44 : null;
    }

    static String text(ZipFile zip, String name) throws IOException {
        ZipEntry entry = zip.getEntry(name);
        if (entry == null) {
            return "";
        }
        try (InputStream in = zip.getInputStream(entry)) {
            byte[] bytes = in.readNBytes(1_048_577);
            if (bytes.length > 1_048_576) throw new IOException("Oversized metadata: " + name);
            return new String(bytes, StandardCharsets.UTF_8);
        }
    }
}
