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
import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.jar.JarOutputStream;
import static org.junit.jupiter.api.Assertions.*;

class SignaturesTest {
    private static final String HASH = "a".repeat(64);

    private static Signatures.Match parse(String data) throws IOException {
        return Signatures.find(new BufferedReader(new StringReader(data)),HASH,true);
    }

    @Test void exactMatchOnly() throws Exception {
        assertNull(parse("b".repeat(64)+"\tExample\tLab"));
        assertEquals("Example",parse("\uFEFF# comment\n\n"+HASH.toUpperCase()+"\tExample\tLab").family());
        assertThrows(IOException.class, () -> parse("abc\tExample\tLab"));
        assertThrows(IOException.class, () -> parse(HASH+"\tA\tLab\n"+HASH+"\tB\tLab"));
    }

    @Test void uniqueBundledHashesWithSources() throws Exception {
        var seen = new java.util.HashSet<String>();
        try (var stream = Signatures.class.getResourceAsStream("/jarprobe/signatures.tsv")) {
            assertNotNull(stream);
            var reader = new BufferedReader(new InputStreamReader(stream, java.nio.charset.StandardCharsets.UTF_8));
            for (String line; (line = reader.readLine()) != null;) {
                if (line.isBlank() || line.startsWith("#")) continue;
                String[] row = line.split("\t", -1);
                assertEquals(3, row.length);
                assertTrue(seen.add(row[0].toLowerCase(java.util.Locale.ROOT)), row[0]);
                assertTrue(row[2].startsWith("https://"));
                var match = Signatures.lookup(row[0]);
                assertNotNull(match);
                assertFalse(match.local());
                assertEquals(row[1], match.family());
            }
        }
        assertFalse(seen.isEmpty());
    }

    @Test void summaryShowsTheReleaseDateOfTheBundledDatabase() {
        assertTrue(Signatures.summary().matches(".*\\b[1-9]\\d*\\b.*\\d{4}-\\d{2}-\\d{2}"), Signatures.summary());
    }

    @Test void shippedIndicators() throws Exception {
        assertEquals("SilentNet",Signatures.lookup("be181fda1892fb98a22967486f153b70b2435c01c88229070b1a830c7620d0c7").family());
        assertEquals("Stargazers Minecraft campaign",Signatures.lookup("5590eaa4f11a6ed4351bc983e47d9dfd91245b89f3108bfd8b7f86e40d00b9fa").family());
        assertEquals("STRRAT",Signatures.lookup("3380d42b418582b6f23cfd749f3f0851d9bffc66b51b338885f8aa7559479054").family());
        assertEquals("WeedHack",Signatures.lookup("f2100e1f73477bc565f8909e069942dac1f884654ed4ba213ca9a84b1e761ab8").family());
    }

    @Test void matchPreventsExecution(@TempDir Path temp) throws Exception {
        var file = temp.resolve("empty.jar");
        try (var jar = new JarOutputStream(Files.newOutputStream(file))) { jar.finish(); }
        String digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file)));
        Path db = Files.writeString(temp.resolve("signatures.tsv"),digest+"\tTestFamily\tLocal fixture");
        String old = System.setProperty("jarprobe.signatures",db.toString());
        try {
            var report = Scan.run(file,new Scan.Options(Duration.ofSeconds(1),false,temp));
            assertFalse(report.run().executed());
            assertTrue(report.run().skippedReason().contains("SHA-256"));
            assertEquals(100,report.assessment().score().points());
            assertEquals(Verdict.DANGEROUS,report.verdict());
            assertEquals(Assessment.Kind.KNOWN_HASH,report.assessment().threats().getFirst().kind());
            assertTrue(report.reasons().getFirst().contains("TestFamily"));
            assertEquals("TestFamily",report.identification().exactFamily());
            assertEquals("BLOCKED",report.identification().execution());
            assertTrue(report.identification().profiles().isEmpty());
            Files.writeString(db,"# removed");
            assertNull(Signatures.lookup(digest));
        } finally {
            if (old == null) System.clearProperty("jarprobe.signatures");
            else System.setProperty("jarprobe.signatures",old);
        }
    }
}
