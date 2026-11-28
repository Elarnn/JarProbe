/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.staticanalysis.rules;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.elarnn.jarprobe.core.Category;
import io.github.elarnn.jarprobe.core.Finding;
import io.github.elarnn.jarprobe.core.Lang;
import io.github.elarnn.jarprobe.core.RiskLevel;
import io.github.elarnn.jarprobe.staticanalysis.Findings;
import io.github.elarnn.jarprobe.staticanalysis.ResourceEntry;
import io.github.elarnn.jarprobe.staticanalysis.StaticRule;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Fabric mod metadata from fabric.mod.json: id, version, entry points (classes the loader
 * calls first), declared mixin configs and nested jars.
 */
public final class FabricModRule implements StaticRule {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Override
    public List<Finding> checkResource(ResourceEntry entry) {
        if (!entry.name().equals("fabric.mod.json")) {
            return List.of();
        }
        JsonNode root;
        try {
            root = JSON.readTree(entry.content());
        } catch (IOException e) {
            root = null;
        }
        if (root == null || !root.isObject()) {
            return List.of(Findings.inResource(Category.METADATA, RiskLevel.INFO, entry,
                    Lang.t("fabric.mod.json could not be parsed as a JSON object",
                            "fabric.mod.json не удалось разобрать как JSON-объект"), List.of("loader=fabric")));
        }

        List<String> evidence = new ArrayList<>();
        evidence.add("loader=fabric");
        String id = root.path("id").asText(null);
        String version = root.path("version").asText(null);
        String name = root.path("name").asText(null);
        addIfPresent(evidence, "id", id);
        addIfPresent(evidence, "version", version);
        // "client" mods are not started by a dedicated server: the report must be able to say so.
        addIfPresent(evidence, "environment", root.path("environment").asText(null));
        for (Map.Entry<String, JsonNode> dependency : root.path("depends").properties()) {
            addIfPresent(evidence, "depends", dependency.getKey());
        }

        for (Map.Entry<String, JsonNode> entrypoint : root.path("entrypoints").properties()) {
            for (JsonNode value : entrypoint.getValue()) {
                // An entry point is either a "class" string or an object {"adapter": ..., "value": "class"}.
                String target = value.isTextual() ? value.asText() : value.path("value").asText(null);
                addIfPresent(evidence, "entrypoint." + entrypoint.getKey(), target);
            }
        }
        for (JsonNode mixin : root.path("mixins")) {
            addIfPresent(evidence, "mixinConfig", mixin.isTextual() ? mixin.asText() : mixin.path("config").asText(null));
        }
        for (JsonNode jar : root.path("jars")) {
            addIfPresent(evidence, "nestedJar", jar.path("file").asText(null));
        }

        String title = name != null ? name : id != null ? id : Lang.t("no id", "без id");
        return List.of(Findings.inResource(Category.METADATA, RiskLevel.INFO, entry,
                Lang.t("Fabric mod: ", "Мод Fabric: ") + title + (version != null ? " " + version : ""), evidence));
    }

    private static void addIfPresent(List<String> evidence, String key, String value) {
        if (value != null && !value.isBlank()) {
            evidence.add(key + "=" + value);
        }
    }
}
