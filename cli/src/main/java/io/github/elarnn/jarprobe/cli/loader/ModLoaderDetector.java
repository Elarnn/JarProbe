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
}
