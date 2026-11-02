package io.github.elarnn.jarprobe.cli.loader;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Optional;
import java.util.zip.ZipFile;

/**
 * Determines the loader type from the same metadata files the static rules look for
 * FabricModRule/ForgeModRule: fabric.mod.json, META-INF/neoforge.mods.toml, META-INF/mods.toml.
 * NeoForge is checked before Forge: its mods.toml lies in the same place as Forge's,
 * while neoforge.mods.toml is specific to it alone.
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
            if (zip.getEntry("META-INF/mods.toml") != null) {
                return Optional.of(LoaderType.FORGE);
            }
            return Optional.empty();
        }
    }

    /**
     * Name of the mod kind for the report: a loader (Fabric, Forge, NeoForge) or a server plugin by plugin.yml.
     * Empty if the jar has no mod or plugin metadata.
     */
    public static Optional<String> describe(Path jar) throws IOException {
        Optional<LoaderType> loader = detect(jar);
        if (loader.isPresent()) {
            return Optional.of(switch (loader.get()) {
                case FABRIC -> "Fabric";
                case FORGE -> "Forge";
                case NEOFORGE -> "NeoForge";
            });
        }
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            return zip.getEntry("plugin.yml") != null ? Optional.of("плагин (plugin.yml)") : Optional.empty();
        }
    }
}
