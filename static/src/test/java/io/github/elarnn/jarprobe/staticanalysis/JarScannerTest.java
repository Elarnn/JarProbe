/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.staticanalysis;

import io.github.elarnn.jarprobe.core.Finding;
import io.github.elarnn.jarprobe.core.Lang;
import io.github.elarnn.jarprobe.core.RiskLevel;
import io.github.elarnn.jarprobe.staticanalysis.fixtures.Fixtures;
import io.github.elarnn.jarprobe.staticanalysis.fixtures.MethodReferences;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Archive traversal on jars assembled in memory: safety limits and non-standard content. */
class JarScannerTest {

    @TempDir
    Path tempDir;

    private final JarScanner scanner = JarScanner.withDefaultRules();

    @Test
    void stopsAtMaximumNestingDepth() throws IOException {
        byte[] archive = zip("readme.txt", "innermost".getBytes(StandardCharsets.UTF_8));
        for (int level = 0; level < JarScanner.MAX_DEPTH + 2; level++) {
            archive = zip("inner.jar", archive);
        }

        List<Finding> findings = scan("deep.jar", archive);

        Finding tooDeep = only(findings, "Архивы вложены глубже");
        assertEquals(RiskLevel.MEDIUM, tooDeep.risk());
    }

    @Test
    void scansClassHiddenUnderOtherExtension() throws IOException {
        List<Finding> findings = scan("hidden.jar", zip("assets/data.bin", Fixtures.bytes(MethodReferences.class)));

        assertEquals(RiskLevel.HIGH, only(findings, "Байткод класса спрятан").risk());
        // A hidden class is still analyzed by the rules.
        Finding exec = only(findings, "Ссылка на Runtime.exec()");
        assertTrue(exec.evidence().contains("location=hidden.jar!/assets/data.bin"), exec.evidence().toString());
    }

    @Test
    void debugProbesNameAloneDoesNotExemptUnknownBytecode() throws IOException {
        List<Finding> findings = scan("other.jar", zip("DebugProbesKt.bin", Fixtures.bytes(MethodReferences.class)));
        assertEquals(RiskLevel.HIGH, only(findings, "Байткод класса спрятан").risk());
        only(findings, "Ссылка на Runtime.exec()");
    }

    @Test
    void describesFindingsInEnglishWhenTheLanguageIsEnglish() throws IOException {
        Lang before = Lang.current();
        Lang.set(Lang.EN);
        try {
            List<Finding> findings = scan("hidden.jar", zip("assets/data.bin", Fixtures.bytes(MethodReferences.class)));

            assertEquals(RiskLevel.HIGH, only(findings, "Class bytecode is hidden").risk());
            only(findings, "A reference to Runtime.exec()");
        } finally {
            Lang.set(before);
        }
    }

    @Test
    void reportsBrokenClassInsteadOfFailing() throws IOException {
        byte[] broken = {(byte) 0xCA, (byte) 0xFE, (byte) 0xBA, (byte) 0xBE, 0, 0, 0, 65, 1, 2, 3};

        List<Finding> findings = scan("broken.jar", zip("Broken.class", broken));

        assertEquals(1, findings.size(), findings.toString());
        Finding finding = findings.get(0);
        assertTrue(finding.description().startsWith("Байткод класса испорчен"), findings.toString());
        assertEquals(RiskLevel.HIGH, finding.risk());
        // Nothing is left of the pool in these eleven bytes, and the scanner says so instead of guessing.
        assertTrue(finding.evidence().contains("pool=не читается"), finding.evidence().toString());
    }

    @Test
    void scansDumpedClassFilesOncePerContent() throws IOException {
        Path dumps = Files.createDirectories(tempDir.resolve("jarprobe-dumps"));
        byte[] dumped = Fixtures.bytes(MethodReferences.class);
        Files.write(dumps.resolve("Payload-1.class"), dumped);
        Files.write(dumps.resolve("Payload-2.class"), dumped);

        List<Finding> findings = scanner.scanClassFiles(dumps);

        Finding exec = only(findings, "Ссылка на Runtime.exec()");
        assertTrue(exec.evidence().contains("location=jarprobe-dumps/Payload-1.class"), exec.evidence().toString());
    }

    private List<Finding> scan(String fileName, byte[] archive) throws IOException {
        Path jar = tempDir.resolve(fileName);
        Files.write(jar, archive);
        return scanner.scan(jar);
    }

    private static Finding only(List<Finding> findings, String descriptionPrefix) {
        List<Finding> matching = findings.stream().filter(f -> f.description().startsWith(descriptionPrefix)).toList();
        assertEquals(1, matching.size(), findings.toString());
        return matching.get(0);
    }

    private static byte[] zip(String entryName, byte[] content) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry(entryName));
            zip.write(content);
            zip.closeEntry();
        }
        return bytes.toByteArray();
    }
}
