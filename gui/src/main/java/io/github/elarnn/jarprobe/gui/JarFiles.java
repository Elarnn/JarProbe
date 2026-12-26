/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.gui;

import java.io.File;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/** Choosing the file to inspect from those dropped onto the window. */
final class JarFiles {

    private JarFiles() {
    }

    static List<Path> inputs(List<File> files) {
        return files.stream().filter(f -> f.isDirectory() || (f.isFile()
                && f.getName().toLowerCase(Locale.ROOT).endsWith(".jar"))).map(File::toPath).toList();
    }

    /** The first regular file with the .jar extension (any case); folders and other files are skipped. */
    static Optional<Path> pick(List<File> files) {
        return files.stream()
                .filter(File::isFile)
                .filter(file -> file.getName().toLowerCase(Locale.ROOT).endsWith(".jar"))
                .map(File::toPath)
                .findFirst();
    }
}
