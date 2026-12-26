/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.staticanalysis.rules;

import io.github.elarnn.jarprobe.core.RiskLevel;
import io.github.elarnn.jarprobe.staticanalysis.fixtures.Fixtures;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.tree.MethodInsnNode;

import java.io.File;
import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ApiContextTest {
    private static class Examples {
        static URLClassLoader file(File file) throws IOException {
            return new URLClassLoader(new URL[]{file.toURI().toURL()});
        }

        static URLClassLoader unknown(URL url) {
            return new URLClassLoader(new URL[]{url});
        }

        static void version() throws IOException {
            java.net.URI.create("https://api.github.com/repos/example/mod/releases/latest").toURL().openStream();
        }

        static void asset() throws IOException {
            java.net.URI.create("https://api.github.com/repos/example/mod/releases/latest/asset").toURL().openStream();
        }

        static void marker(String[] args) {}

        static void same(Path dir) throws IOException {
            Path path = dir.resolve("sample.txt");
            Files.write(path, new byte[0]);
            marker(new String[]{"wscript.exe", path.toString()});
        }

        static void different(Path dir) throws IOException {
            Path path = dir.resolve("sample.txt");
            Path other = dir.resolve("other.txt");
            Files.write(path, new byte[0]);
            marker(new String[]{"wscript.exe", other.toString()});
        }
    }

    @Test
    void versionReadDiscountIsLimitedToMetadata() {
        var findings = new DangerousApiCallRule().checkClass(Fixtures.entry(Examples.class));
        assertEquals(RiskLevel.LOW, findings.stream().filter(f -> "version".equals(f.methodName())
                && f.evidence().contains("api=java.net.URL.openStream")).findFirst().orElseThrow().risk());
        assertEquals(RiskLevel.MEDIUM, findings.stream().filter(f -> "asset".equals(f.methodName())
                && f.evidence().contains("api=java.net.URL.openStream")).findFirst().orElseThrow().risk());
    }

    @Test
    void distinguishesFileUrlsAndUnresolvedUrls() {
        var findings = new DangerousApiCallRule().checkClass(Fixtures.entry(Examples.class));
        assertEquals(RiskLevel.MEDIUM, findings.stream().filter(f -> "file".equals(f.methodName()))
                .findFirst().orElseThrow().risk());
        assertEquals(RiskLevel.HIGH, findings.stream().filter(f -> "unknown".equals(f.methodName()))
                .findFirst().orElseThrow().risk());
    }

    @Test
    void onlyTheSameWrittenPathMatches() {
        var entry = Fixtures.entry(Examples.class);
        // Patch the inert marker only in the ASM tree. No executable class is created.
        for (var method : entry.classNode().methods) {
            for (var insn : method.instructions) {
                if (insn instanceof MethodInsnNode call && call.name.equals("marker")) {
                    call.owner = "java/lang/Runtime";
                    call.name = "exec";
                    call.desc = "([Ljava/lang/String;)Ljava/lang/Process;";
                }
            }
        }
        var critical = new DangerousApiCallRule().checkClass(entry).stream()
                .filter(f -> f.risk() == RiskLevel.CRITICAL).toList();
        assertEquals(1, critical.size());
        assertEquals("same", critical.getFirst().methodName());
    }
}
