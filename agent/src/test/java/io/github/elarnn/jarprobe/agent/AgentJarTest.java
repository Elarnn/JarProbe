/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.agent;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * agent.jar goes onto the system classpath of the server under test. Fabric Loader stops with "duplicate ASM classes
 * found on classpath" when it finds org.objectweb.asm there next to its own copy, so the ASM inside the agent has to
 * live in a package of its own - and nothing in the jar may still point to the old one.
 */
class AgentJarTest {

    private static final Path AGENT_JAR = Path.of(System.getProperty("jarprobe.agentJar"));
    private static final String OLD = "org/objectweb/asm";
    private static final String NEW = "jprobe/shaded/asm";

    @Test
    void theAsmInsideTheAgentHasItsOwnPackage() throws IOException {
        try (ZipFile jar = new ZipFile(AGENT_JAR.toFile())) {
            List<String> names = jar.stream().map(ZipEntry::getName).toList();

            assertTrue(names.contains(NEW + "/ClassReader.class"), "ASM не перенесён: " + names.size() + " записей");
            assertTrue(names.contains(NEW + "/tree/ClassNode.class"), "asm-tree не перенесён");
            assertEquals(List.of(), names.stream().filter(name -> name.startsWith("org/objectweb/")).toList(),
                    "в agent.jar остались классы org.objectweb: Fabric Loader такой агент не запустит");
        }
    }

    @Test
    void noClassOfTheAgentStillMentionsTheOldPackage() throws IOException {
        List<String> stale = new ArrayList<>();
        try (ZipFile jar = new ZipFile(AGENT_JAR.toFile())) {
            for (ZipEntry entry : jar.stream().filter(e -> e.getName().endsWith(".class")).toList()) {
                String text = new String(jar.getInputStream(entry).readAllBytes(), StandardCharsets.ISO_8859_1);
                if (text.contains(OLD) || text.contains(OLD.replace('/', '.'))) {
                    stale.add(entry.getName());
                }
            }
        }
        assertEquals(List.of(), stale, "классы всё ещё ссылаются на org.objectweb.asm");
    }
}
