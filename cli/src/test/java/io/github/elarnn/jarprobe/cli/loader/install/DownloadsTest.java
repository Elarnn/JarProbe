/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli.loader.install;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Stage 17c: the only downloader of JarProbe goes to the official addresses and nowhere else. There is no real
 * network here - the "official" source is a server on localhost serving files the test made up itself.
 */
class DownloadsTest {

    private static final URI FOREIGN = URI.create("https://evil.example.invalid/installer.jar");

    @TempDir
    Path tempDir;

    private FakeSource source;
    private Sources sources;
    private Downloads downloads;

    @BeforeEach
    void start() throws IOException {
        source = new FakeSource();
        sources = source.sources();
        downloads = new Downloads(sources);
    }

    @AfterEach
    void stop() {
        source.close();
    }

    @Test
    void readsAListAndTheSizeOfAFile() throws Exception {
        source.put("/fabric/loader", "[{\"version\": \"0.16.9\", \"stable\": true}]");
        byte[] installer = "fake installer".getBytes(StandardCharsets.UTF_8);
        source.put("/fabric/installer.jar", installer);

        assertEquals("[{\"version\": \"0.16.9\", \"stable\": true}]", downloads.text(source.uri("/fabric/loader")));
        assertEquals(installer.length, downloads.size(source.uri("/fabric/installer.jar")));
    }

    @Test
    void aFileThatIsNotThereIsNotAnError() throws Exception {
        // A constructed address of a version the maven has no installer for: the caller tries the next version.
        assertThrows(Downloads.Missing.class, () -> downloads.size(source.uri("/forge/1.0.0-1.2.3/installer.jar")));
        assertThrows(Downloads.Missing.class, () -> downloads.text(source.uri("/nothing")));
        assertEquals(Optional.empty(), downloads.publishedSha1(source.uri("/nothing")));
    }

    @Test
    void anAddressOutsideTheOfficialListIsRefused() {
        IOException refused = assertThrows(IOException.class, () -> downloads.text(FOREIGN));
        assertTrue(refused.getMessage().contains("не входит в список официальных источников"), refused.getMessage());
        assertFalse(refused instanceof Downloads.Missing);
    }

    @Test
    void withoutHttpsThereIsNoDownloadAtAll() {
        // The real Sources require https; the fake source on localhost is the only place plain http is allowed.
        Downloads strict = new Downloads(new Sources(sources.minecraftVersions(), sources.fabricGame(),
                sources.fabricLoaders(), sources.fabricInstallers(), sources.fabricMaven(),
                sources.forgePromotions(), sources.forgeMaven(),
                sources.neoForgeVersions(), sources.neoForgeMaven(), sources.minecraftEula(), sources.hosts(), true));

        IOException refused = assertThrows(IOException.class, () -> strict.text(source.uri("/fabric/loader")));
        assertTrue(refused.getMessage().contains("только https"), refused.getMessage());
    }

    @Test
    void aRedirectInsideTheListIsFollowedAndOneOutOfItIsRefused() throws Exception {
        source.put("/fabric/real-installer.jar", "fake installer".getBytes(StandardCharsets.UTF_8));
        source.redirect("/fabric/moved.jar", source.uri("/fabric/real-installer.jar").toString());
        source.redirect("/fabric/away.jar", FOREIGN.toString());

        assertEquals(14, downloads.size(source.uri("/fabric/moved.jar")));
        IOException refused = assertThrows(IOException.class, () -> downloads.size(source.uri("/fabric/away.jar")));
        assertTrue(refused.getMessage().contains(FOREIGN.toString()), refused.getMessage());
        assertTrue(refused.getMessage().contains("не входит в список официальных источников"), refused.getMessage());
    }

    @Test
    void aCircleOfRedirectsStops() {
        source.redirect("/a.jar", source.uri("/b.jar").toString());
        source.redirect("/b.jar", source.uri("/a.jar").toString());

        IOException refused = assertThrows(IOException.class, () -> downloads.size(source.uri("/a.jar")));
        assertTrue(refused.getMessage().contains("Слишком много перенаправлений"), refused.getMessage());
    }

    @Test
    void whatWasDownloadedIsComparedWithThePublishedSha1() throws Exception {
        byte[] bytes = "fake installer of a loader".getBytes(StandardCharsets.UTF_8);
        source.put("/fabric/installer.jar", bytes);
        source.publishSha1("/fabric/installer.jar", sha1(bytes));
        URI uri = source.uri("/fabric/installer.jar");
        Path file = tempDir.resolve("installer.jar");

        String downloaded = downloads.download(uri, file, written -> {
        });

        assertArrayEqualsOf(bytes, file);
        assertEquals(sha1(bytes), downloaded);
        assertEquals(Optional.of(sha1(bytes)), downloads.publishedSha1(uri));
        downloads.verify(uri, downloaded, downloads.publishedSha1(uri));

        // A file replaced on the way: the hash does not match and nothing is installed.
        IOException broken = assertThrows(IOException.class,
                () -> downloads.verify(uri, sha1("something else".getBytes(StandardCharsets.UTF_8)),
                        downloads.publishedSha1(uri)));
        assertTrue(broken.getMessage().contains("не совпал с опубликованным sha1"), broken.getMessage());
    }

    @Test
    void withoutAPublishedSha1ThereIsNothingToCompareWith() throws Exception {
        byte[] bytes = "fake installer".getBytes(StandardCharsets.UTF_8);
        source.put("/forge/installer.jar", bytes);
        URI uri = source.uri("/forge/installer.jar");

        String downloaded = downloads.download(uri, tempDir.resolve("forge.jar"), written -> {
        });

        assertEquals(Optional.empty(), downloads.publishedSha1(uri));
        downloads.verify(uri, downloaded, Optional.empty());
    }

    @Test
    void theProgressOfADownloadIsToldAsItGoes() throws Exception {
        byte[] bytes = new byte[300_000];
        source.put("/forge/big-installer.jar", bytes);
        long[] last = {0};

        downloads.download(source.uri("/forge/big-installer.jar"), tempDir.resolve("big.jar"),
                written -> last[0] = written);

        assertEquals(bytes.length, last[0]);
    }

    private static void assertArrayEqualsOf(byte[] expected, Path file) throws IOException {
        assertEquals(HexFormat.of().formatHex(expected), HexFormat.of().formatHex(Files.readAllBytes(file)));
    }

    private static String sha1(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(bytes));
    }
}
