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
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Mixin configs: the mod modifies the bytecode of other classes (the game's, other mods') as they are loaded.
 * A config is recognized by its content - JSON with "package" and "mixins"/"client"/"server" lists -
 * not by file name: the name can be anything.
 */
public final class MixinConfigRule implements StaticRule {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int MAX_CONFIG_BYTES = 1024 * 1024;
    private static final List<String> MIXIN_LISTS = List.of("mixins", "client", "server");

    @Override
    public List<Finding> checkResource(ResourceEntry entry) {
        if (!entry.name().endsWith(".json") || entry.content().length > MAX_CONFIG_BYTES
                || !new String(entry.content(), StandardCharsets.UTF_8).contains("\"package\"")) {
            return List.of();
        }
        JsonNode root;
        try {
            root = JSON.readTree(entry.content());
        } catch (IOException e) {
            return List.of();
        }
        if (root == null || !root.path("package").isTextual()
                || MIXIN_LISTS.stream().noneMatch(list -> root.path(list).isArray())) {
            return List.of();
        }

        String mixinPackage = root.path("package").asText();
        List<String> evidence = new ArrayList<>();
        evidence.add("package=" + mixinPackage);
        int count = 0;
        for (String list : MIXIN_LISTS) {
            for (JsonNode mixin : root.path(list)) {
                if (mixin.isTextual()) {
                    evidence.add("mixin." + list + "=" + mixinPackage + "." + mixin.asText());
                    count++;
                }
            }
        }
        // A config plugin is a mod class that Mixin calls before applying the mixins.
        if (root.path("plugin").isTextual()) {
            evidence.add("plugin=" + root.path("plugin").asText());
        }
        String fileName = entry.name().substring(entry.name().lastIndexOf('/') + 1);
        return List.of(Findings.inResource(Category.CLASS_LOADING, RiskLevel.LOW, entry,
                Lang.t("Mixin config " + fileName + " (mixins: " + count + ") - the mod changes the bytecode of other classes on loading",
                        "Mixin-конфиг " + fileName + " (миксинов: " + count + ") — мод изменяет байткод других классов при загрузке"),
                evidence));
    }
}
