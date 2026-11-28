/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.staticanalysis;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A minimal subset of TOML for mod metadata (mods.toml, neoforge.mods.toml): top-level keys and [[name]] table arrays
 * with key = value strings. Multi-line strings are skipped, other tables are read but not kept.
 */
public record Toml(Map<String, String> root, Map<String, List<Map<String, String>>> arrays) {

    public List<Map<String, String>> tables(String name) {
        return arrays.getOrDefault(name, List.of());
    }

    public static Toml parse(String text) {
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
