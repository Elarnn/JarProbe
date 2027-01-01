/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The loader may read the classes of its own server or client for the mod, so their names have to be known. */
class TemplateClassesTest {

    @TempDir
    Path template;

    @Test
    void theClassesOfAllJarsOfTheTemplateAreKnown() throws IOException {
        byte[] server = jar(Map.of("net/minecraft/server/Main.class", new byte[1]));
        write("server.jar", jar(Map.of("META-INF/versions/1.21.1/server-1.21.1.jar", server,
                "net/minecraft/bundler/Main.class", new byte[1])));
        write("libraries/com/google/gson/gson.jar", jar(Map.of("com/google/gson/Gson.class", new byte[1])));
        write("libraries/broken.jar", "not a zip".getBytes(StandardCharsets.UTF_8));
        write("config/notes.txt", new byte[1]);

        assertEquals(Set.of("net.minecraft.server.Main", "net.minecraft.bundler.Main", "com.google.gson.Gson"),
                TemplateClasses.of(template));
    }

    @Test
    void theNamesOfFabricAreKnownOnlyForTheClassesThisGameHas() throws IOException {
        write("server.jar", jar(Map.of("abc.class", new byte[1], "abd$a.class", new byte[1])));
        for (String header : new String[]{"v1", "tiny\t2\t0"}) {
            String kind = header.equals("v1") ? "CLASS" : "c";
            write("libraries/intermediary.jar", jar(Map.of("mappings/mappings.tiny", String.join("\n",
                    header + "\tofficial\tintermediary",
                    kind + "\tabc\tnet/minecraft/class_1",
                    kind + "\tabd$a\tnet/minecraft/class_2$class_3",
                    kind + "\tzzz\tnet/minecraft/class_310",
                    "FIELD\tabc\tI\ta\tfield_1").getBytes(StandardCharsets.UTF_8))));

            assertEquals(Set.of("abc", "abd$a", "net.minecraft.class_1", "net.minecraft.class_2$class_3"),
                    TemplateClasses.of(template));
        }
    }

    @Test
    void aMissingTemplateAddsNothing() {
        assertEquals(Set.of(), TemplateClasses.of(template.resolve("missing")));
    }

    private void write(String name, byte[] bytes) throws IOException {
        Path file = template.resolve(name);
        Files.createDirectories(file.getParent());
        Files.write(file, bytes);
    }

    private static byte[] jar(Map<String, byte[]> entries) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream out = new ZipOutputStream(bytes)) {
            for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                out.putNextEntry(new ZipEntry(entry.getKey()));
                out.write(entry.getValue());
                out.closeEntry();
            }
        }
        return bytes.toByteArray();
    }
}
