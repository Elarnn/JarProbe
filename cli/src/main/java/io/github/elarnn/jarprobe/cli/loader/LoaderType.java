/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli.loader;

/** Type of the mod loader, determined from the metadata in the jar. */
public enum LoaderType {
    FABRIC("Fabric", "https://fabricmc.net/use/server/"),
    FORGE("Forge", "https://files.minecraftforge.net/net/minecraftforge/forge/"),
    NEOFORGE("NeoForge", "https://neoforged.net/");

    private final String title;
    private final String officialSite;

    LoaderType(String title, String officialSite) {
        this.title = title;
        this.officialSite = officialSite;
    }

    /** Name for the report: «Fabric», «Forge», «NeoForge». */
    public String title() {
        return title;
    }

    /**
     * Where the server installer of the loader is downloaded: a fixed address, never taken from the jar.
     * JarProbe only shows it; the user downloads and installs the server themselves.
     */
    public String officialSite() {
        return officialSite;
    }
}
