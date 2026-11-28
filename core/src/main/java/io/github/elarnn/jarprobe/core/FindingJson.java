/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.core;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * JSON serialization of findings. The agent's event stream is stored in JSON Lines format -
 * one finding per line: the file stays readable even if the process under inspection
 * is killed mid-work (for example by the timeout), which cannot be said of a JSON array without the closing bracket.
 */
public final class FindingJson {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private FindingJson() {
    }

    public static String toJson(Finding finding) {
        try {
            return MAPPER.writeValueAsString(finding);
        } catch (JsonProcessingException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static Finding fromJson(String json) throws IOException {
        return MAPPER.readValue(json, Finding.class);
    }

    public static List<Finding> readLines(Path file) throws IOException {
        List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        List<Finding> findings = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            if (line.isBlank()) {
                continue;
            }
            try {
                findings.add(fromJson(line));
            } catch (IOException e) {
                throw new IOException(file + ":" + (i + 1) + Lang.t(": invalid finding: ", ": некорректная находка: ") + e.getMessage(), e);
            }
        }
        return findings;
    }
}
