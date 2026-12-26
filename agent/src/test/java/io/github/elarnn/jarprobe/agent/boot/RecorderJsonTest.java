/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.agent.boot;

import io.github.elarnn.jarprobe.core.Category;
import io.github.elarnn.jarprobe.core.Finding;
import io.github.elarnn.jarprobe.core.FindingJson;
import io.github.elarnn.jarprobe.core.RiskLevel;
import io.github.elarnn.jarprobe.core.Source;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.OpenOption;
import java.nio.file.StandardOpenOption;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/** Recorder builds JSON by hand - check that core reads it as an ordinary finding. */
class RecorderJsonTest {

    @Test
    void channelDefaultsToReadAndRespectsWriteOptions() {
        assertEquals("READ", Recorder.channelMode(new OpenOption[0]));
        assertEquals("WRITE", Recorder.channelMode(new OpenOption[]{StandardOpenOption.APPEND}));
        assertEquals("WRITE", Recorder.channelMode(new OpenOption[]{StandardOpenOption.WRITE, StandardOpenOption.CREATE}));
        assertEquals("READ_WRITE", Recorder.channelMode(new OpenOption[]{StandardOpenOption.READ, StandardOpenOption.WRITE}));
        assertEquals("CHANNEL", Recorder.channelMode(null));
    }

    @Test
    void specialCharactersSurviveRoundTrip() throws IOException {
        String tricky = "C:\\Users\\Имя\\\"файл\".txt\nвторая строка\tтаб \u0001 конец";

        String line = Recorder.jsonLine("FILE", "LOW", "com.example.Mod$Inner", "run", tricky,
                List.of("path=" + tricky, "at com.example.Mod.run(Mod.java:1)"));

        assertFalse(line.contains("\n"), "находка должна занимать одну строку");
        Finding expected = new Finding(Source.DYNAMIC, Category.FILE, RiskLevel.LOW,
                "com.example.Mod$Inner", "run", tricky,
                List.of("path=" + tricky, "at com.example.Mod.run(Mod.java:1)"));
        assertEquals(expected, FindingJson.fromJson(line));
    }

    @Test
    void missingOriginIsWrittenAsNull() throws IOException {
        String line = Recorder.jsonLine("NETWORK", "MEDIUM", null, null, "Сетевое подключение", List.of());

        Finding finding = FindingJson.fromJson(line);

        assertEquals(null, finding.className());
        assertEquals(null, finding.methodName());
        assertEquals(List.of(), finding.evidence());
    }
}
