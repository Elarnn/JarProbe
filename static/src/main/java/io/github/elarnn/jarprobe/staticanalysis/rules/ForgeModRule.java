/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.staticanalysis.rules;

import io.github.elarnn.jarprobe.core.Category;
import io.github.elarnn.jarprobe.core.Finding;
import io.github.elarnn.jarprobe.core.Lang;
import io.github.elarnn.jarprobe.core.RiskLevel;
import io.github.elarnn.jarprobe.staticanalysis.Findings;
import io.github.elarnn.jarprobe.staticanalysis.ResourceEntry;
import io.github.elarnn.jarprobe.staticanalysis.StaticRule;
import io.github.elarnn.jarprobe.staticanalysis.Toml;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Forge/NeoForge mod metadata from META-INF/mods.toml and META-INF/neoforge.mods.toml:
 * loader, id, version, name and declared mixin configs ([[mixins]] config = "...").
 * A minimal subset of TOML is parsed - [[...]] tables and key = value strings.
 */
public final class ForgeModRule implements StaticRule {

    @Override
    public List<Finding> checkResource(ResourceEntry entry) {
        String loader = switch (entry.name()) {
            case "META-INF/mods.toml" -> "forge";
            case "META-INF/neoforge.mods.toml" -> "neoforge";
            default -> null;
        };
        if (loader == null) {
            return List.of();
        }

        Toml toml = Toml.parse(new String(entry.content(), StandardCharsets.UTF_8));
        List<String> common = new ArrayList<>();
        common.add("loader=" + loader);
        addIfPresent(common, "modLoader", toml.root().get("modLoader"));
        for (Map<String, String> mixin : toml.tables("mixins")) {
            addIfPresent(common, "mixinConfig", mixin.get("config"));
        }

        List<Map<String, String>> mods = toml.tables("mods");
        if (mods.isEmpty()) {
            return List.of(Findings.inResource(Category.METADATA, RiskLevel.INFO, entry,
                    Lang.t("Forge metadata without a mod description ([[mods]])",
                            "Метаданные Forge без описания мода ([[mods]])"), common));
        }
        List<Finding> findings = new ArrayList<>();
        for (Map<String, String> mod : mods) {
            List<String> evidence = new ArrayList<>(common);
            addIfPresent(evidence, "id", mod.get("modId"));
            addIfPresent(evidence, "version", mod.get("version"));
            String title = mod.getOrDefault("displayName", mod.getOrDefault("modId", Lang.t("no id", "без id")));
            String version = mod.get("version");
            findings.add(Findings.inResource(Category.METADATA, RiskLevel.INFO, entry,
                    Lang.t("", "Мод ") + (loader.equals("forge") ? "Forge" : "NeoForge") + Lang.t(" mod: ", ": ")
                            + title
                            + (version != null ? " " + version : ""), evidence));
        }
        return findings;
    }

    private static void addIfPresent(List<String> evidence, String key, String value) {
        if (value != null && !value.isBlank()) {
            evidence.add(key + "=" + value);
        }
    }
}
