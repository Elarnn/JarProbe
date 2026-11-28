/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FindingJsonTest {

    private static final Finding NETWORK_FINDING = new Finding(
            Source.DYNAMIC, Category.NETWORK, RiskLevel.MEDIUM,
            "com.example.Mod$Inner", "connect",
            "Сетевое подключение к localhost:8080",
            List.of("host=localhost", "port=8080", "at com.example.Mod$Inner.connect(Mod.java:10)"));

    @TempDir
    Path tempDir;

    @Test
    void roundTripKeepsAllFields() throws IOException {
        String json = FindingJson.toJson(NETWORK_FINDING);

        assertFalse(json.contains("\n"), "одна находка должна занимать одну строку");
        assertEquals(NETWORK_FINDING, FindingJson.fromJson(json));
    }

    @Test
    void classAndMethodMayBeMissing() throws IOException {
        Finding finding = new Finding(Source.STATIC, Category.OBFUSCATION, RiskLevel.LOW,
                null, null, "Короткие бессмысленные имена классов", null);

        Finding restored = FindingJson.fromJson(FindingJson.toJson(finding));

        assertNull(restored.className());
        assertNull(restored.methodName());
        assertTrue(restored.evidence().isEmpty());
    }

    @Test
    void readLinesSkipsBlankLines() throws IOException {
        Path file = tempDir.resolve("events.jsonl");
        Files.writeString(file, FindingJson.toJson(NETWORK_FINDING) + "\n\n" + FindingJson.toJson(NETWORK_FINDING) + "\n");

        assertEquals(List.of(NETWORK_FINDING, NETWORK_FINDING), FindingJson.readLines(file));
    }

    @Test
    void readLinesReportsBrokenLineNumber() throws IOException {
        Path file = tempDir.resolve("events.jsonl");
        Files.writeString(file, FindingJson.toJson(NETWORK_FINDING) + "\n{\"source\":\"DYNAMIC\"}\n");

        IOException error = assertThrows(IOException.class, () -> FindingJson.readLines(file));
        assertTrue(error.getMessage().contains("events.jsonl:2"), error.getMessage());
    }
}
