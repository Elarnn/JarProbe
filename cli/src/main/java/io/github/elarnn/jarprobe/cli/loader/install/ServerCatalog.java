/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli.loader.install;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.elarnn.jarprobe.cli.loader.LoaderType;
import io.github.elarnn.jarprobe.cli.loader.ServerTemplate;
import io.github.elarnn.jarprobe.cli.loader.Version;
import io.github.elarnn.jarprobe.core.Lang;
import org.w3c.dom.Document;
import org.w3c.dom.NodeList;
import org.xml.sax.SAXException;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;

/**
 * Which server versions can be installed (stage 17c), read from the official lists only: the Mojang version
 * manifest, meta.fabricmc.net, promotions_slim.json of Forge and maven-metadata.xml of NeoForge.
 *
 * Only stable versions are offered: a Minecraft release (not a snapshot) that Mojang published, a stable Fabric
 * Loader, the recommended build of Forge, a NeoForge version without the beta mark. The lists are read once per
 * instance - one install asks each of them a single time.
 */
public final class ServerCatalog {

    /** A Minecraft version and the loader versions for it, both newest first. */
    public record Option(Version minecraft, List<Version> loaderVersions) {
    }

    private static final Comparator<Version> NEWEST_FIRST = Comparator.<Version>naturalOrder().reversed();

    private final Sources sources;
    private final Downloads downloads;
    private final ObjectMapper json = new ObjectMapper();
    private final Map<LoaderType, List<Option>> options = new EnumMap<>(LoaderType.class);
    private List<Version> minecraftReleases;
    private URI fabricInstaller;

    ServerCatalog(Sources sources, Downloads downloads) {
        this.sources = sources;
        this.downloads = downloads;
    }

    /** What the loader can be installed for, the newest Minecraft first. */
    public List<Option> options(LoaderType loader) throws IOException, InterruptedException {
        List<Option> known = options.get(loader);
        if (known != null) {
            return known;
        }
        List<Option> found = switch (loader) {
            case FABRIC -> fabric();
            case FORGE -> forge();
            case NEOFORGE -> neoForge();
        };
        options.put(loader, found);
        return found;
    }

    /** The address of the official installer of this version; for Fabric the one installer of all versions. */
    public URI installer(LoaderType loader, Version minecraft, Version loaderVersion)
            throws IOException, InterruptedException {
        return switch (loader) {
            case FABRIC -> fabricInstaller();
            case FORGE -> URI.create(sources.forgeMaven() + minecraft + "-" + loaderVersion
                    + "/forge-" + minecraft + "-" + loaderVersion + "-installer.jar");
            case NEOFORGE -> URI.create(sources.neoForgeMaven() + loaderVersion
                    + "/neoforge-" + loaderVersion + "-installer.jar");
        };
    }

    /** Fabric Loader does not depend on the Minecraft version: every supported release gets the same loaders. */
    private List<Option> fabric() throws IOException, InterruptedException {
        List<Version> loaders = stableVersions(sources.fabricLoaders());
        if (loaders.isEmpty()) {
            return List.of();
        }
        List<Version> game = stableVersions(sources.fabricGame());
        return releases().stream()
                .filter(release -> game.stream().anyMatch(release::equals))
                .map(release -> new Option(release, loaders))
                .toList();
    }

    /** promotions_slim.json: 1.20.1-recommended is the stable build, 1.20.1-latest the newest one. */
    private List<Option> forge() throws IOException, InterruptedException {
        JsonNode promos = json.readTree(downloads.text(sources.forgePromotions())).path("promos");
        Map<String, Map<String, Version>> byMinecraft = new LinkedHashMap<>();
        promos.fieldNames().forEachRemaining(name -> {
            int dash = name.lastIndexOf('-');
            if (dash <= 0) {
                return;
            }
            Version version = Version.parse(promos.path(name).asText("")).orElse(null);
            if (version != null) {
                byMinecraft.computeIfAbsent(name.substring(0, dash), key -> new LinkedHashMap<>())
                        .put(name.substring(dash + 1).toLowerCase(Locale.ROOT), version);
            }
        });
        return options(release -> {
            Map<String, Version> promoted = byMinecraft.get(release.toString());
            if (promoted == null) {
                return List.of();
            }
            // The recommended build first: it is the stable one, the latest may be newer but untested.
            return distinct(List.of("recommended", "latest").stream()
                    .map(promoted::get)
                    .filter(version -> version != null)
                    .toList());
        });
    }

    /** maven-metadata.xml: all versions of NeoForge, where 21.1.77 means Minecraft 1.21.1. */
    private List<Option> neoForge() throws IOException, InterruptedException {
        Map<String, List<Version>> byMinecraft = new TreeMap<>();
        for (String text : xmlValues(downloads.text(sources.neoForgeVersions()), "version")) {
            if (text.toLowerCase(Locale.ROOT).matches(".*(beta|alpha|rc|pre).*")) {
                continue;
            }
            Version version = Version.parse(text).orElse(null);
            String minecraft = version == null ? null : ServerTemplate.minecraftOfNeoForge(text);
            if (minecraft != null) {
                byMinecraft.computeIfAbsent(minecraft, key -> new ArrayList<>()).add(version);
            }
        }
        return options(release -> {
            List<Version> versions = byMinecraft.get(release.toString());
            return versions == null ? List.of() : versions.stream().sorted(NEWEST_FIRST).toList();
        });
    }

    /** The Minecraft releases, newest first, each with the loader versions found for it. */
    private List<Option> options(Function<Version, List<Version>> loaderVersions)
            throws IOException, InterruptedException {
        List<Option> found = new ArrayList<>();
        for (Version release : releases()) {
            List<Version> versions = loaderVersions.apply(release);
            if (!versions.isEmpty()) {
                found.add(new Option(release, versions));
            }
        }
        return List.copyOf(found);
    }

    /** The released Minecraft versions from the Mojang manifest, newest first; snapshots are not offered. */
    private List<Version> releases() throws IOException, InterruptedException {
        if (minecraftReleases == null) {
            List<Version> found = new ArrayList<>();
            for (JsonNode version : json.readTree(downloads.text(sources.minecraftVersions())).path("versions")) {
                if (version.path("type").asText("").equals("release")) {
                    Version.parse(version.path("id").asText("")).ifPresent(found::add);
                }
            }
            minecraftReleases = distinct(found.stream().sorted(NEWEST_FIRST).toList());
        }
        return minecraftReleases;
    }

    /** The newest stable fabric-installer; its address comes from the list, and is checked like any other. */
    private URI fabricInstaller() throws IOException, InterruptedException {
        if (fabricInstaller == null) {
            for (JsonNode entry : json.readTree(downloads.text(sources.fabricInstallers()))) {
                if (entry.path("stable").asBoolean(false)) {
                    String url = entry.path("url").asText("");
                    if (!url.isBlank()) {
                        fabricInstaller = URI.create(url);
                        break;
                    }
                }
            }
            if (fabricInstaller == null) {
                throw new IOException(Lang.t("The list " + sources.fabricInstallers()
                        + " has no stable Fabric installer", "В списке " + sources.fabricInstallers()
                        + " нет стабильного установщика Fabric"));
            }
        }
        return fabricInstaller;
    }

    /** The stable entries of a meta.fabricmc.net list, in the order the list gives them (newest first). */
    private List<Version> stableVersions(URI list) throws IOException, InterruptedException {
        List<Version> found = new ArrayList<>();
        for (JsonNode entry : json.readTree(downloads.text(list))) {
            if (entry.path("stable").asBoolean(false)) {
                Version.parse(entry.path("version").asText("")).ifPresent(found::add);
            }
        }
        return distinct(found);
    }

    private static List<Version> distinct(List<Version> versions) {
        List<Version> found = new ArrayList<>();
        for (Version version : versions) {
            if (found.stream().noneMatch(version::equals)) {
                found.add(version);
            }
        }
        return List.copyOf(found);
    }

    /** The text of every &lt;tag&gt; of the document. The parser is closed: no external entities, no doctype. */
    private static List<String> xmlValues(String xml, String tag) throws IOException {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            factory.setExpandEntityReferences(false);
            Document document = factory.newDocumentBuilder()
                    .parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
            NodeList nodes = document.getElementsByTagName(tag);
            List<String> values = new ArrayList<>();
            for (int i = 0; i < nodes.getLength(); i++) {
                String text = nodes.item(i).getTextContent();
                if (text != null && !text.isBlank()) {
                    values.add(text.strip());
                }
            }
            return values;
        } catch (ParserConfigurationException | SAXException e) {
            throw new IOException(Lang.t("The version list does not look like maven-metadata.xml: ",
                    "Список версий не похож на maven-metadata.xml: ") + e.getMessage(), e);
        }
    }
}
