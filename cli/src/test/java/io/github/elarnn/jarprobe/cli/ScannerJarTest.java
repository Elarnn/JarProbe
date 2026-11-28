/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/** The built scanner.jar is run exactly as in the stage check: java -jar scanner.jar scan <file.jar>. */
class ScannerJarTest {

    private static final Path SCANNER_JAR = Path.of(System.getProperty("jarprobe.scannerJar"));
    private static final Path SAMPLES_DIR = Path.of(System.getProperty("jarprobe.samplesDir"));

    @TempDir
    Path tempDir;

    @Test
    void scansSampleAndWritesTextJsonAndHtmlReports() throws Exception {
        Path json = tempDir.resolve("report.json");
        Path html = tempDir.resolve("report.html");
        String java = ProcessHandle.current().info().command().orElseThrow();
        Process process = new ProcessBuilder(java,
                "-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8",
                // The scanner creates run folders in the temp folder - let it be the test folder.
                "-Djava.io.tmpdir=" + tempDir,
                "-jar", SCANNER_JAR.toString(),
                "scan", SAMPLES_DIR.resolve("loader-sample.jar").toString(),
                "--json", json.toString(),
                "--html", html.toString())
                .redirectErrorStream(true)
                .start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        if (!process.waitFor(120, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            fail("scanner.jar did not finish:\n" + output);
        }

        // Without --lang the scanner speaks English.
        assertEquals(0, process.exitValue(), output);
        assertTrue(output.contains("VERDICT: DANGEROUS"), output);
        assertTrue(output.contains("Found by static analysis, confirmed by the run"), output);

        JsonNode report = new ObjectMapper().readTree(json.toFile());
        assertEquals("DANGEROUS", report.path("verdict").asText());
        assertTrue(report.path("confirmed").size() >= 3, report.toPrettyString());
        assertEquals(0, report.path("run").path("exitCode").asInt(-1));

        String htmlText = Files.readString(html, StandardCharsets.UTF_8);
        assertTrue(htmlText.startsWith("<!DOCTYPE html>"), htmlText.substring(0, Math.min(60, htmlText.length())));
        assertTrue(htmlText.contains("<html lang=\"en\">"), htmlText.substring(0, Math.min(60, htmlText.length())));
        assertTrue(htmlText.contains("DANGEROUS"), "the HTML has no verdict");
    }

    @Test
    void wrongArgumentsPrintUsageInEnglish() throws IOException, InterruptedException {
        String output = runWithoutScan();

        assertTrue(output.contains("Usage:"), output);
    }

    @Test
    void langRuSwitchesToRussian() throws IOException, InterruptedException {
        String output = runWithoutScan("--lang", "ru");

        assertTrue(output.contains("Использование:"), output);
    }

    private String runWithoutScan(String... args) throws IOException, InterruptedException {
        String java = ProcessHandle.current().info().command().orElseThrow();
        List<String> command = new ArrayList<>(List.of(java, "-Dstderr.encoding=UTF-8", "-jar", SCANNER_JAR.toString()));
        command.addAll(List.of(args));
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        process.waitFor(60, TimeUnit.SECONDS);
        assertEquals(1, process.exitValue(), output);
        return output;
    }
}
