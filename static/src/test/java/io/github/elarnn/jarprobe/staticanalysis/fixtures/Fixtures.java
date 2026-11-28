/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.staticanalysis.fixtures;

import io.github.elarnn.jarprobe.staticanalysis.ClassEntry;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.ClassNode;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;

/**
 * The fixture classes in this package are compiled by javac together with the tests; the rules are checked on their
 * real bytecode. Fixture code is never executed - the test only reads their .class files.
 */
public final class Fixtures {

    private Fixtures() {
    }

    public static ClassEntry entry(Class<?> type) {
        ClassNode classNode = new ClassNode();
        new ClassReader(bytes(type)).accept(classNode, ClassReader.SKIP_FRAMES);
        return new ClassEntry("fixture!/" + resource(type), classNode);
    }

    public static byte[] bytes(Class<?> type) {
        try (InputStream in = type.getClassLoader().getResourceAsStream(resource(type))) {
            return in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String resource(Class<?> type) {
        return type.getName().replace('.', '/') + ".class";
    }
}
