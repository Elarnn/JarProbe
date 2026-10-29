package io.github.elarnn.jarprobe.staticanalysis.rules;

import io.github.elarnn.jarprobe.core.Category;
import io.github.elarnn.jarprobe.core.Finding;
import io.github.elarnn.jarprobe.core.RiskLevel;
import io.github.elarnn.jarprobe.staticanalysis.Findings;
import io.github.elarnn.jarprobe.staticanalysis.ResourceEntry;
import io.github.elarnn.jarprobe.staticanalysis.StaticRule;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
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
                    "Метаданные Forge без описания мода ([[mods]])", common));
        }
        List<Finding> findings = new ArrayList<>();
        for (Map<String, String> mod : mods) {
            List<String> evidence = new ArrayList<>(common);
            addIfPresent(evidence, "id", mod.get("modId"));
            addIfPresent(evidence, "version", mod.get("version"));
            String title = mod.getOrDefault("displayName", mod.getOrDefault("modId", "без id"));
            String version = mod.get("version");
            findings.add(Findings.inResource(Category.METADATA, RiskLevel.INFO, entry,
                    "Мод " + (loader.equals("forge") ? "Forge" : "NeoForge") + ": " + title
                            + (version != null ? " " + version : ""), evidence));
        }
        return findings;
    }

    private static void addIfPresent(List<String> evidence, String key, String value) {
        if (value != null && !value.isBlank()) {
            evidence.add(key + "=" + value);
        }
    }

    /** Top-level keys and [[name]] table arrays - nothing more is needed for mod metadata. */
    private record Toml(Map<String, String> root, Map<String, List<Map<String, String>>> arrays) {

        List<Map<String, String>> tables(String name) {
            return arrays.getOrDefault(name, List.of());
        }

        static Toml parse(String text) {
            Map<String, String> root = new LinkedHashMap<>();
            Map<String, List<Map<String, String>>> arrays = new LinkedHashMap<>();
            Map<String, String> current = root;
            String multilineDelimiter = null;

            for (String rawLine : text.split("\\R")) {
                String line = rawLine.trim();
                if (multilineDelimiter != null) {
                    if (line.contains(multilineDelimiter)) {
                        multilineDelimiter = null;
                    }
                    continue;
                }
                if (line.isEmpty() || line.startsWith("#")) {
                    continue;
                }
                if (line.startsWith("[[")) {
                    int end = line.indexOf("]]");
                    String name = (end > 2 ? line.substring(2, end) : line.substring(2)).trim();
                    current = new LinkedHashMap<>();
                    arrays.computeIfAbsent(name, key -> new ArrayList<>()).add(current);
                    continue;
                }
                if (line.startsWith("[")) {
                    current = new LinkedHashMap<>();
                    continue;
                }
                int equals = line.indexOf('=');
                if (equals <= 0) {
                    continue;
                }
                String key = unquote(line.substring(0, equals).trim());
                String value = line.substring(equals + 1).trim();
                for (String delimiter : List.of("'''", "\"\"\"")) {
                    if (value.startsWith(delimiter)) {
                        if (!value.substring(delimiter.length()).contains(delimiter)) {
                            multilineDelimiter = delimiter;
                        }
                        value = null;
                        break;
                    }
                }
                if (value != null) {
                    current.put(key, value(value));
                }
            }
            return new Toml(root, arrays);
        }

        private static String value(String raw) {
            if (raw.startsWith("\"") || raw.startsWith("'")) {
                char quote = raw.charAt(0);
                int end = raw.indexOf(quote, 1);
                return end > 0 ? raw.substring(1, end) : raw.substring(1);
            }
            int comment = raw.indexOf('#');
            return (comment >= 0 ? raw.substring(0, comment) : raw).trim();
        }

        private static String unquote(String key) {
            return key.length() >= 2 && (key.startsWith("\"") || key.startsWith("'")) ? key.substring(1, key.length() - 1) : key;
        }
    }
}
