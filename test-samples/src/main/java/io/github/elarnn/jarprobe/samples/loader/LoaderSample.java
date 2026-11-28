/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.samples.loader;

import java.lang.invoke.MethodHandles;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;

/**
 * A synthetic sample: defines a class from a base64 string in three ways -
 * its own ClassLoader.defineClass, MethodHandles.Lookup.defineClass and URLClassLoader
 * (the class is written to a temp folder). The run() method is called via reflection.
 * The "payload" class itself is harmless: it only prints a string.
 */
public final class LoaderSample {

    // Compiled io.github.elarnn.jarprobe.samples.loader.DynamicPayload:
    // public static void run() { System.out.println("loader-sample: dynamic payload executed"); }
    private static final String PAYLOAD_BASE64 =
            "yv66vgAAAEEAGQoAAgADBwAEDAAFAAYBABBqYXZhL2xhbmcvT2JqZWN0AQAGPGluaXQ+AQADKClWCQAIAAkHAAoMAAsADAEAEGph"
            + "dmEvbGFuZy9TeXN0ZW0BAANvdXQBABVMamF2YS9pby9QcmludFN0cmVhbTsIAA4BACdsb2FkZXItc2FtcGxlOiBkeW5hbWlj"
            + "IHBheWxvYWQgZXhlY3V0ZWQKABAAEQcAEgwAEwAUAQATamF2YS9pby9QcmludFN0cmVhbQEAB3ByaW50bG4BABUoTGphdmEv"
            + "bGFuZy9TdHJpbmc7KVYHABYBADdpby9naXRodWIvZWxhcm5uL2phcnByb2JlL3NhbXBsZXMvbG9hZGVyL0R5bmFtaWNQYXls"
            + "b2FkAQAEQ29kZQEAA3J1bgAhABUAAgAAAAAAAgABAAUABgABABcAAAARAAEAAQAAAAUqtwABsQAAAAAACQAYAAYAAQAXAAAA"
            + "FQACAAAAAAAJsgAHEg22AA+xAAAAAAAA";

    private LoaderSample() {
    }

    public static void main(String[] args) throws Exception {
        byte[] bytecode = Base64.getDecoder().decode(PAYLOAD_BASE64);
        String className = String.join(".", "io", "github", "elarnn", "jarprobe", "samples", "loader", "DynamicPayload");

        runPayload(new BytesClassLoader().define(className, bytecode));

        runPayload(MethodHandles.lookup().defineClass(bytecode));

        Path dir = Files.createTempDirectory("jarprobe-loader-sample");
        Path classFile = dir.resolve(className.replace('.', '/') + ".class");
        Files.createDirectories(classFile.getParent());
        Files.write(classFile, bytecode);
        try (URLClassLoader urlLoader = new URLClassLoader(new URL[]{dir.toUri().toURL()},
                ClassLoader.getPlatformClassLoader())) {
            runPayload(Class.forName(className, true, urlLoader));
        }
    }

    private static void runPayload(Class<?> payloadClass) throws ReflectiveOperationException {
        Method run = payloadClass.getMethod("run");
        run.invoke(null);
    }

    private static final class BytesClassLoader extends ClassLoader {

        BytesClassLoader() {
            super(LoaderSample.class.getClassLoader());
        }

        Class<?> define(String name, byte[] bytes) {
            return defineClass(name, bytes, 0, bytes.length);
        }
    }
}
