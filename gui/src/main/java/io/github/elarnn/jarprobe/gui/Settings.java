/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.gui;

import io.github.elarnn.jarprobe.core.Lang;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.Properties;

/**
 * What the window remembers between starts: the language and the Modrinth choice, in ~/.jarprobe/settings.properties.
 * The system property jarprobe.settings points elsewhere (the tests keep it in their build folder).
 */
final class Settings {

    private static final String LANGUAGE = "language";

    private Settings() {
    }

    static Path file() {
        String override = System.getProperty("jarprobe.settings");
        if (override != null && !override.isBlank()) {
            return Path.of(override);
        }
        return Path.of(System.getProperty("user.home"), ".jarprobe", "settings.properties");
    }

    /** The saved language; empty when nothing is saved or the file is unreadable - then the default stays. */
    static Optional<Lang> language(Path file) {
        if (!Files.isRegularFile(file)) {
            return Optional.empty();
        }
        try (Reader in = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            Properties properties = new Properties();
            properties.load(in);
            String code = properties.getProperty(LANGUAGE);
            return code == null ? Optional.empty() : Optional.of(Lang.of(code));
        } catch (IOException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    static void saveLanguage(Path file, Lang lang) throws IOException {
        save(file, LANGUAGE, lang.code());
    }

    static boolean enabled(String name,boolean fallback) {
        try (Reader in = Files.newBufferedReader(file(), StandardCharsets.UTF_8)) {
            var props = new Properties();
            props.load(in);
            return Boolean.parseBoolean(props.getProperty(name,Boolean.toString(fallback)));
        } catch (IOException | IllegalArgumentException e) { return fallback; }
    }

    static void save(Path file,String key,String value) throws IOException {
        Properties properties = new Properties();
        if (Files.isRegularFile(file)) {
            try (Reader in = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                properties.load(in);
            }
        }
        properties.setProperty(key, value);
        Path parent = file.toAbsolutePath().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        try (Writer out = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
            properties.store(out, "JarProbe window settings");
        }
    }
}
