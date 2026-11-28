/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli.loader.fixtures;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;

/** Builds a working jar with a Main-Class and the classes it needs - for test fixtures. */
public final class TestJars {

    private TestJars() {
    }

    /**
     * @param mainClass the Main-Class of the jar
     * @param extra     other classes to put into the jar: what the main one calls or writes out itself
     */
    public static void writeRunnableJar(Path jar, Class<?> mainClass, Class<?>... extra) throws IOException {
        Manifest manifest = new Manifest();
        manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        manifest.getMainAttributes().put(Attributes.Name.MAIN_CLASS, mainClass.getName());

        List<Class<?>> classes = new ArrayList<>();
        classes.add(mainClass);
        classes.addAll(List.of(extra));
        try (OutputStream file = Files.newOutputStream(jar);
             JarOutputStream out = new JarOutputStream(file, manifest)) {
            for (Class<?> type : classes) {
                String classFile = type.getName().replace('.', '/') + ".class";
                try (InputStream classBytes = type.getClassLoader().getResourceAsStream(classFile)) {
                    out.putNextEntry(new JarEntry(classFile));
                    classBytes.transferTo(out);
                    out.closeEntry();
                }
            }
        }
    }
}
