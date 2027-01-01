/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Names of the classes that come with a prepared server or client: Minecraft, the loader, their libraries and the
 * dependencies put there by the user. They are read from the template and never from the run folder: the mod can write
 * there. What cannot be read adds no names, and then the classes stay unknown.
 */
final class TemplateClasses {

    /** Fabric runs Minecraft under names of its own and keeps the table of them in a library. */
    private static final String MAPPINGS = "mappings/mappings.tiny";

    private TemplateClasses() {
    }

    static Set<String> of(Path template) {
        Set<String> names = new HashSet<>();
        List<Path> jars;
        try (Stream<Path> files = Files.walk(template)) {
            jars = files.filter(file -> file.toString().endsWith(".jar") && Files.isRegularFile(file)).toList();
        } catch (IOException | UncheckedIOException e) {
            return names;
        }
        for (Path jar : jars) {
            try {
                names.addAll(ServerNoise.classesOf(jar));
            } catch (IOException e) {
                // A broken jar: the loader could not read its classes either.
            }
        }
        for (Path jar : jars) {
            try {
                names.addAll(renamed(jar, names));
            } catch (IOException e) {
                // Without the table the classes of Minecraft are unknown.
            }
        }
        return names;
    }

    /**
     * The names Fabric gives to the classes of this game. The table covers the client and the server together, so a
     * name counts only when the jar of the game really has the class: a free name could be taken by the mod.
     */
    private static Set<String> renamed(Path jar, Set<String> names) throws IOException {
        Set<String> renamed = new HashSet<>();
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            ZipEntry table = zip.getEntry(MAPPINGS);
            if (table == null) {
                return renamed;
            }
            try (BufferedReader lines = new BufferedReader(
                    new InputStreamReader(zip.getInputStream(table), StandardCharsets.UTF_8))) {
                String header = lines.readLine();
                if (header == null || !header.endsWith("\tofficial\tintermediary")) {
                    return renamed;
                }
                for (String line = lines.readLine(); line != null; line = lines.readLine()) {
                    String[] cells = line.split("\t");
                    // A class is marked "CLASS" in the first version of the format and "c" in the second.
                    if (cells.length >= 3 && ("CLASS".equals(cells[0]) || "c".equals(cells[0]))
                            && names.contains(cells[1].replace('/', '.'))) {
                        renamed.add(cells[2].replace('/', '.'));
                    }
                }
            }
        }
        return renamed;
    }
}
