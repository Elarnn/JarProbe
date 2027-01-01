/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli.loader.install;

import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Where the automatic installation (stage 17c) is allowed to go. The addresses are hardcoded here: nothing from the
 * scanned jar, from the report or from the user's input ever becomes a download address.
 *
 * {@link #OFFICIAL} is the only set used in work: the official version lists and the official mavens of the loaders,
 * over HTTPS only. The constructor is open for the tests, which replace all of it with a local server on
 * localhost serving fake files - the tests never touch the real network.
 *
 * @param minecraftVersions the Mojang version manifest: which Minecraft versions are released
 * @param fabricGame        the Minecraft versions Fabric supports
 * @param fabricLoaders     the versions of Fabric Loader
 * @param fabricInstallers  the versions of fabric-installer (the jar that prepares a server)
 * @param fabricMaven       prefix of the Fabric maven, where Fabric API lies
 * @param forgePromotions   promotions_slim.json: the recommended and the latest Forge per Minecraft version
 * @param forgeMaven        prefix of the Forge maven, where the installer of a version lies
 * @param neoForgeVersions  maven-metadata.xml of NeoForge: all its versions
 * @param neoForgeMaven     prefix of the NeoForge maven
 * @param minecraftEula     the text of the Minecraft EULA: only opened in the browser, never downloaded
 * @param hosts             the only hosts a download may go to; a redirect out of this set is refused
 * @param requireHttps      off only in the tests, where the fake source is plain http on localhost
 * @param adoptiumAssets    prefix of the Adoptium API of Eclipse Temurin builds: «prefix + 21 + /hotspot?…»;
 *                          null - Java is not downloaded
 */
public record Sources(URI minecraftVersions, URI fabricGame, URI fabricLoaders, URI fabricInstallers,
                      String fabricMaven, URI forgePromotions, String forgeMaven, URI neoForgeVersions,
                      String neoForgeMaven, URI minecraftEula, Set<String> hosts, boolean requireHttps, String adoptiumAssets) {

    /** The addresses of Mojang, FabricMC, MinecraftForge and NeoForged - the only ones JarProbe downloads from. */
    public static final Sources OFFICIAL = new Sources(
            URI.create("https://piston-meta.mojang.com/mc/game/version_manifest_v2.json"),
            URI.create("https://meta.fabricmc.net/v2/versions/game"),
            URI.create("https://meta.fabricmc.net/v2/versions/loader"),
            URI.create("https://meta.fabricmc.net/v2/versions/installer"),
            "https://maven.fabricmc.net/",
            URI.create("https://files.minecraftforge.net/net/minecraftforge/forge/promotions_slim.json"),
            "https://maven.minecraftforge.net/net/minecraftforge/forge/",
            URI.create("https://maven.neoforged.net/releases/net/neoforged/neoforge/maven-metadata.xml"),
            "https://maven.neoforged.net/releases/net/neoforged/neoforge/",
            URI.create("https://aka.ms/MinecraftEULA"),
            Set.of("piston-meta.mojang.com", "piston-data.mojang.com", "libraries.minecraft.net", "resources.download.minecraft.net", "meta.fabricmc.net", "maven.fabricmc.net",
                    "files.minecraftforge.net", "maven.minecraftforge.net", "maven.neoforged.net",
                    // Eclipse Temurin: the list of builds, the releases on GitHub they point to and the storage
                    // GitHub redirects the download to.
                    "api.adoptium.net", "github.com", "release-assets.githubusercontent.com",
                    "objects.githubusercontent.com"),
            true,
            "https://api.adoptium.net/v3/assets/latest/");

    /** Without a source of Java builds: the install of a server then needs a Java that is already on the machine. */
    public Sources(URI minecraftVersions, URI fabricGame, URI fabricLoaders, URI fabricInstallers,
                   String fabricMaven, URI forgePromotions, String forgeMaven, URI neoForgeVersions,
                   String neoForgeMaven, URI minecraftEula, Set<String> hosts, boolean requireHttps) {
        this(minecraftVersions, fabricGame, fabricLoaders, fabricInstallers, fabricMaven, forgePromotions,
                forgeMaven, neoForgeVersions, neoForgeMaven, minecraftEula, hosts, requireHttps, null);
    }

    public Sources {
        hosts = Set.copyOf(hosts);
    }

    /** Whether a download to this address is allowed: the right scheme and a host of the list. */
    public boolean allows(URI uri) {
        if (uri == null || uri.getHost() == null) {
            return false;
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (requireHttps ? !scheme.equals("https") : !List.of("http", "https").contains(scheme)) {
            return false;
        }
        return hosts.contains(uri.getHost().toLowerCase(Locale.ROOT));
    }

    /** For the dialog: the hosts the files come from. */
    public String hostList() {
        return String.join(", ", hosts.stream().sorted().toList());
    }
}
