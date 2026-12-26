/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli;

import io.github.elarnn.jarprobe.core.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Pattern;

/** Offline, exact whole-file SHA-256 matches. Never trust a database supplied inside the target JAR. */
final class Signatures {
    private static final Pattern HASH = Pattern.compile("[0-9a-fA-F]{64}");
    private static final Pattern FAMILY = Pattern.compile("[\\p{L}\\p{N}][\\p{L}\\p{N} ._/-]{0,80}");
    record Match(String family, String source, boolean local, boolean update) {
        Match(String family, String source, boolean local) { this(family,source,local,false); }
        Finding finding(String hash) {
            String origin = update ? Lang.t("update", "обновление") : local ? Lang.t("local", "локальная") : Lang.t("bundled", "встроенная");
            return new Finding(Source.STATIC, Category.FILE, RiskLevel.CRITICAL, null, null,
                    Lang.t("Exact SHA-256 match · ", "Точное совпадение SHA-256 · ") + family + " · " + origin + " · " + source,
                    List.of("hypothesis=KNOWN_HASH","family="+family,"sha256="+hash,"reference="+source,
                            "database="+(update ? "update" : local ? "local" : "bundled")));
        }
    }

    static Match lookup(String sha256) throws IOException {
        String custom = System.getProperty("jarprobe.signatures");
        Path file = custom == null ? Path.of(System.getProperty("user.home"),".jarprobe","signatures.tsv") : Path.of(custom);
        try (var stream = Signatures.class.getResourceAsStream("/jarprobe/signatures.tsv")) {
            if (stream == null) throw new IOException("Missing bundled JarProbe signatures");
            var builtIn = find(new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8)),sha256,false);
            if (builtIn != null) return builtIn;
        }
        if (custom != null || !Files.notExists(file)) try (var input = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            var match = find(input,sha256,true);
            if (match != null) return match;
        } catch (IOException e) {
            throw new IOException("JarProbe signatures " + file + " — " + e.getMessage(), e);
        }
        Path cache = SignatureUpdates.cache();
        if (Files.notExists(cache)) return null;
        try (var input = Files.newBufferedReader(cache, StandardCharsets.UTF_8)) {
            var match = find(input,sha256,false);
            return match == null ? null : new Match(match.family(),match.source(),false,true);
        }
    }

    static Match find(BufferedReader input, String sha256, boolean local) throws IOException {
        int number = 0;
        Match match = null;
        for (String line; (line = input.readLine()) != null;) {
            number++;
            if (number == 1 && line.startsWith("\uFEFF")) line = line.substring(1);
            if (line.isBlank() || line.stripLeading().startsWith("#")) continue;
            String[] fields = line.split("\t",-1);
            if (fields.length != 3 || !HASH.matcher(fields[0]).matches() || !FAMILY.matcher(fields[1]).matches()
                    || fields[2].isBlank() || fields[2].length() > 500 || fields[2].chars().anyMatch(Character::isISOControl))
                throw new IOException("Invalid signature at line " + number + " (SHA-256, family, source separated by tabs)");
            if (!fields[0].equalsIgnoreCase(sha256)) continue;
            if (match != null && !match.family().equalsIgnoreCase(fields[1]))
                throw new IOException("Conflicting family labels at line " + number);
            match = new Match(fields[1], fields[2], local);
        }
        return match;
    }

    private Signatures() {}
}
