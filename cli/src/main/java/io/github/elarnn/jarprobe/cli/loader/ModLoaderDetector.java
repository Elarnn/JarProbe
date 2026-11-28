/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli.loader;

import io.github.elarnn.jarprobe.core.Lang;
import io.github.elarnn.jarprobe.staticanalysis.Toml;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Optional;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Determines the loader type from the same metadata files the static rules look for
 * FabricModRule/ForgeModRule: fabric.mod.json, META-INF/neoforge.mods.toml, META-INF/mods.toml.
 * NeoForge is checked before Forge: its mods.toml lies in the same place as Forge's,
 * while neoforge.mods.toml is specific to it alone. NeoForge for 1.20.1-1.20.4 still used mods.toml: such a mod is
 * recognized by its dependency on neoforge.
 */
public final class ModLoaderDetector {

    private ModLoaderDetector() {
    }

    public static Optional<LoaderType> detect(Path modJar) throws IOException {
        try (ZipFile zip = new ZipFile(modJar.toFile())) {
            if (zip.getEntry("fabric.mod.json") != null) {
                return Optional.of(LoaderType.FABRIC);
            }
            if (zip.getEntry("META-INF/neoforge.mods.toml") != null) {
                return Optional.of(LoaderType.NEOFORGE);
            }
            ZipEntry modsToml = zip.getEntry("META-INF/mods.toml");
            if (modsToml != null) {
                return Optional.of(dependsOnNeoForge(zip, modsToml) ? LoaderType.NEOFORGE : LoaderType.FORGE);
            }
            return Optional.empty();
        }
    }

    private static boolean dependsOnNeoForge(ZipFile zip, ZipEntry modsToml) throws IOException {
        String text;
        try (InputStream in = zip.getInputStream(modsToml)) {
            text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        return ModRequirements.dependencies(Toml.parse(text)).stream()
                .anyMatch(dependency -> "neoforge".equals(dependency.getOrDefault("modId", "").toLowerCase(Locale.ROOT)));
    }

    /**
     * Name of the mod kind for the report: a loader (Fabric, Forge, NeoForge) or a server plugin by plugin.yml.
     * Empty if the jar has no mod or plugin metadata.
     */
    public static Optional<String> describe(Path jar) throws IOException {
        Optional<LoaderType> loader = detect(jar);
        if (loader.isPresent()) {
            return Optional.of(loader.get().title());
        }
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            return zip.getEntry("plugin.yml") != null ? Optional.of(Lang.t("plugin (plugin.yml)", "плагин (plugin.yml)")) : Optional.empty();
        }
    }
}
