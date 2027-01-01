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
import io.github.elarnn.jarprobe.cli.loader.ModRequirements.Requirement;
import io.github.elarnn.jarprobe.staticanalysis.Toml;

import java.io.*;
import java.nio.file.Path;
import java.util.*;
import java.util.jar.Manifest;
import java.util.zip.*;

/** Server-visible identities and mandatory external dependencies. Never extract paths from metadata. */
public record ServerMod(Path file, ModRequirements requirements, boolean clientOnly,
                        Map<String, String> ids, Map<String, String> bundled, Map<String, Requirement> needs) {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Set<String> BUILTINS = Set.of("minecraft", "java", "fabricloader");

    public static boolean clientOnly(Path file) throws IOException {
        try (ZipFile zip = new ZipFile(file.toFile())) {
            if (zip.getEntry("fabric.mod.json") == null) return false;
            return "client".equals(JSON.readTree(ModRequirements.text(zip, "fabric.mod.json")).path("environment").asText());
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            return false;
        }
    }

    public static Optional<ServerMod> read(Path file) throws IOException {
        return read(file,false);
    }

    public static Optional<ServerMod> read(Path file, boolean clientSide) throws IOException {
        var requirements = ModRequirements.read(file);
        if (requirements.isEmpty()) return Optional.empty();
        var ids = new LinkedHashMap<String,String>();
        var bundled = new LinkedHashMap<String,String>();
        var needs = new LinkedHashMap<String,Requirement>();
        boolean client = false;
        try (ZipFile zip = new ZipFile(file.toFile())) {
            if (requirements.get().loader() == LoaderType.FABRIC) {
                JsonNode root;
                try {
                    root = JSON.readTree(ModRequirements.text(zip, "fabric.mod.json"));
                } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
                    root = JSON.missingNode();
                }
                if (clientSide && "server".equals(root.path("environment").asText())) return Optional.empty();
                client = "client".equals(root.path("environment").asText());
                identities(root, ids);
                root.path("depends").properties().forEach(entry -> {
                    if (!BUILTINS.contains(entry.getKey()) && valid(entry.getKey()))
                        needs.put(entry.getKey(), ModRequirements.fabricDependency(entry.getValue()));
                });
                if (!client || clientSide) nested(zip, root, bundled, clientSide);
            } else {
                String name = zip.getEntry("META-INF/neoforge.mods.toml") == null
                        ? "META-INF/mods.toml" : "META-INF/neoforge.mods.toml";
                Toml toml = Toml.parse(ModRequirements.text(zip, name));
                for (var mod : toml.arrays().getOrDefault("mods", List.of())) {
                    String id = mod.get("modId");
                    String version = mod.getOrDefault("version", "");
                    if (version.equals("${file.jarVersion}")) {
                        String manifest = ModRequirements.text(zip, "META-INF/MANIFEST.MF");
                        var attrs = new Manifest(new ByteArrayInputStream(manifest.getBytes(java.nio.charset.StandardCharsets.UTF_8))).getMainAttributes();
                        version = Objects.toString(attrs.getValue("Implementation-Version"), "");
                    }
                    if (valid(id)) ids.put(id, version);
                }
                for (var dep : ModRequirements.dependencies(toml)) {
                    String id = dep.get("modId");
                    if (!valid(id) || Set.of("minecraft","forge","neoforge").contains(id)
                            || !ModRequirements.required(dep) || "CLIENT".equalsIgnoreCase(dep.get("side"))) continue;
                    String range = dep.getOrDefault("versionRange", "*");
                    needs.merge(id, Requirement.of(range, VersionRange.maven(range)), Requirement::and);
                }
            }
        }
        return Optional.of(new ServerMod(file, requirements.get(), client, ids, bundled, needs));
    }

    private static boolean valid(String id) {
        return id != null && id.matches("[a-z0-9_-]{1,128}");
    }

    private static void identities(JsonNode root, Map<String,String> ids) {
        String version = root.path("version").asText("");
        String id = root.path("id").asText();
        if (valid(id)) ids.put(id, version);
        for (var alias : root.path("provides"))
            if (valid(alias.asText())) ids.put(alias.asText(), version);
    }

    // Fabric API bundles many individual modules. Bound both compressed container reads and expanded entries.
    private static void nested(ZipFile zip, JsonNode root, Map<String,String> ids, boolean clientSide) {
        int remaining = 32 * 1024 * 1024, count = 0;
        byte[] buffer = new byte[8192];
        for (var item : root.path("jars")) {
            if (++count > 128 || remaining <= 0) break;
            ZipEntry entry = zip.getEntry(item.path("file").asText());
            if (entry == null || entry.getSize() < 0 || entry.getSize() > remaining) continue;
            remaining -= (int) entry.getSize();
            try (var in = new ZipInputStream(zip.getInputStream(entry))) {
                ZipEntry part;
                for (int i = 0; i < 2048 && (part = in.getNextEntry()) != null; i++) {
                    if (part.getName().equals("fabric.mod.json")) {
                        byte[] bytes = in.readNBytes(Math.min(remaining, 262145));
                        remaining -= bytes.length;
                        if (bytes.length <= 262144) {
                            JsonNode child = JSON.readTree(bytes);
                            if (!(clientSide ? "server" : "client").equals(child.path("environment").asText())) identities(child, ids);
                        }
                        break;
                    }
                    int n;
                    while ((n = in.read(buffer)) != -1) if ((remaining -= n) <= 0) return;
                }
            } catch (IOException | IllegalArgumentException ignored) {
                // Leave unreadable embedded modules to the loader.
            }
        }
    }
}
