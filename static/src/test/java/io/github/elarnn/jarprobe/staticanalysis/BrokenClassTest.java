/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.staticanalysis;

import io.github.elarnn.jarprobe.core.Category;
import io.github.elarnn.jarprobe.core.Finding;
import io.github.elarnn.jarprobe.core.RiskLevel;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Classes with deliberately corrupted bytecode: the scanner must not go blind on them. */
class BrokenClassTest {

    @TempDir
    Path tempDir;

    private final JarScanner scanner = JarScanner.withDefaultRules();

    @Test
    void brokenPoolIndexIsHighRiskAndTheStringsAreStillChecked() throws IOException {
        List<Finding> findings = scan(BrokenClasses.withBrokenPoolIndex());

        Finding broken = only(findings, "Байткод класса испорчен");
        assertEquals(RiskLevel.HIGH, broken.risk());
        assertEquals(Category.OBFUSCATION, broken.category());
        // The pool is intact, so it was read entry by entry rather than scanned for leftovers.
        assertTrue(broken.evidence().contains("pool=разобран"), broken.evidence().toString());
        assertTrue(broken.evidence().contains("major=61"), broken.evidence().toString());
        assertStringRulesStillFired(findings);
    }

    @Test
    void brokenHeaderDoesNotHideTheStrings() throws IOException {
        List<Finding> findings = scan(BrokenClasses.withBrokenHeader());

        assertEquals(RiskLevel.HIGH, only(findings, "Байткод класса испорчен").risk());
        assertStringRulesStillFired(findings);
    }

    @Test
    void unknownPoolTagFallsBackToScanningTheWholeFile() throws IOException {
        List<Finding> findings = scan(BrokenClasses.withUnknownPoolTag());

        Finding broken = only(findings, "Байткод класса испорчен");
        assertTrue(broken.evidence().contains("pool=восстановлен частично"), broken.evidence().toString());
        assertStringRulesStillFired(findings);
    }

    @Test
    void validClassIsNotReportedAsBroken() throws IOException {
        List<Finding> findings = scan(BrokenClasses.valid());

        assertFalse(findings.stream().anyMatch(f -> f.description().startsWith("Байткод класса испорчен")),
                findings.toString());
        assertStringRulesStillFired(findings);
    }

    /** The point of the stage: a broken class still goes through the URL and path rules. */
    private static void assertStringRulesStillFired(List<Finding> findings) {
        Finding url = only(findings, "URL в коде");
        assertTrue(url.evidence().contains("string=" + BrokenClasses.URL), url.evidence().toString());

        Finding path = only(findings, "Строка похожа на путь к чувствительным данным");
        assertEquals(RiskLevel.HIGH, path.risk());
        assertTrue(path.evidence().contains("string=" + BrokenClasses.SENSITIVE_PATH), path.evidence().toString());
    }

    private List<Finding> scan(byte[] classFile) throws IOException {
        Path dumps = Files.createDirectories(tempDir.resolve("classes"));
        Files.write(dumps.resolve("Payload.class"), classFile);
        return scanner.scanClassFiles(dumps);
    }

    private static Finding only(List<Finding> findings, String descriptionPrefix) {
        List<Finding> matching = findings.stream().filter(f -> f.description().startsWith(descriptionPrefix)).toList();
        assertEquals(1, matching.size(), findings.toString());
        return matching.get(0);
    }
}
