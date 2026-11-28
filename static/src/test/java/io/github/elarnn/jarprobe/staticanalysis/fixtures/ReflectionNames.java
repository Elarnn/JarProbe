/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.staticanalysis.fixtures;

import java.nio.charset.StandardCharsets;

/** Different ways to get a name for Class.forName - for RuntimeStringRule. Not executed. */
public class ReflectionNames {

    Class<?> constantName() throws ClassNotFoundException {
        return Class.forName("java.lang.String");
    }

    Class<?> builderName() throws ClassNotFoundException {
        return Class.forName(new StringBuilder("java.lang.").append("Str").append("ing").toString());
    }

    Class<?> concatenatedName(String suffix) throws ClassNotFoundException {
        return Class.forName("java.lang." + suffix);
    }

    Class<?> decodedName(byte[] encoded) throws ClassNotFoundException {
        String name = new String(encoded, StandardCharsets.UTF_8);
        return Class.forName(name, false, ReflectionNames.class.getClassLoader());
    }

    Object decryptedMethod(Object target) throws ReflectiveOperationException {
        return target.getClass().getMethod(decrypt("ehq")).invoke(target);
    }

    Class<?> parameterName(String name) throws ClassNotFoundException {
        return Class.forName(name);
    }

    private static String decrypt(String value) {
        return new StringBuilder(value).reverse().toString();
    }
}
