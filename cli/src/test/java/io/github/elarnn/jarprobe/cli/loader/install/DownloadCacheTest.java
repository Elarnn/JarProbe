/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli.loader.install;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.FileInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class DownloadCacheTest {

    @TempDir
    Path temp;

    private DownloadCache cache() {
        // The library chosen in the window is often the default one: it must not be listed twice.
        return new DownloadCache(List.of(temp.resolve("servers"), temp.resolve("servers")), temp.resolve("clients"),
                temp.resolve("java"));
    }

    private Path file(String path, String text) throws IOException {
        Path file = temp.resolve(path);
        Files.createDirectories(file.getParent());
        return Files.writeString(file, text);
    }

    private List<String> names() throws IOException {
        return cache().list().stream().map(item -> item.dir().getFileName().toString()).toList();
    }

    @Test
    void listsOnlyWhatJarProbeDownloaded() throws IOException {
        Path eula = file("servers/fabric-1.21.1-0.16.14/eula.txt",
                "# The JarProbe user accepted it themselves in the server install dialog.\neula=true");
        file("servers/fabric-1.21.1-0.16.14/libraries/a.jar", "12345");
        file("servers/forge-old/eula.txt", "# Пользователь JarProbe принял её сам в диалоге установки сервера.\neula=true");
        file("servers/my-server/eula.txt", "eula=true");
        file("clients/fabric-1.21.11-0.20.1/client.info", "1.21.11\n0.20.1\n29");
        file("clients/notes/readme.txt", "mine");
        file("java/21/release", "JAVA_VERSION=21");
        file("java/custom/release", "JAVA_VERSION=21");

        List<DownloadCache.Item> items = cache().list();
        assertEquals(List.of(DownloadCache.Kind.SERVER, DownloadCache.Kind.SERVER, DownloadCache.Kind.CLIENT,
                DownloadCache.Kind.JAVA), items.stream().map(DownloadCache.Item::kind).toList());
        assertEquals(List.of("fabric-1.21.1-0.16.14", "forge-old", "fabric-1.21.11-0.20.1", "21"), names());
        assertTrue(items.get(2).title().contains("1.21.11"));
        assertEquals(Files.size(eula) + 5, items.get(0).bytes());
    }

    @Test
    void windowsClientsAreListedApart() throws IOException {
        file("clients/fabric-1.21.1-0.16.14/client.info", "1.21.1\n0.16.14\n17");
        Path windows = file("clients/windows/fabric-1.21.1-0.16.14/client.info", "1.21.1\n0.16.14\n17");

        List<DownloadCache.Item> items = cache().list();
        assertEquals(2, items.size());
        assertTrue(items.get(1).title().endsWith("Windows"));
        cache().delete(items.get(1));
        assertFalse(Files.exists(windows));
        assertEquals(List.of(items.get(0)), cache().list());
    }

    @Test
    void deletesTheChosenFolderAndNothingElse() throws IOException {
        file("servers/fabric-a/eula.txt", "# JarProbe");
        file("servers/fabric-b/eula.txt", "# JarProbe");
        Path own = file("servers/my-server/eula.txt", "eula=true");

        cache().delete(cache().list().get(0));

        assertFalse(Files.exists(temp.resolve("servers/fabric-a")));
        assertTrue(Files.exists(own));
        assertEquals(List.of("fabric-b"), names());
        try (var left = Files.list(temp.resolve("servers"))) {
            assertEquals(2, left.count(), "the folder moved aside is still there");
        }
    }

    @Test
    void offersAbandonedDownloadsButNotARunningOne() throws IOException {
        Path old = file("clients/.client-old/client.jar", "x").getParent();
        file("clients/.client-new/client.jar", "x");
        Files.setLastModifiedTime(old, FileTime.from(Instant.now().minusSeconds(7200)));

        assertEquals(List.of(".client-old"), names());
        cache().delete(cache().list().get(0));
        assertFalse(Files.exists(old));
    }

    @Test
    void missingFoldersMeanAnEmptyCache() throws IOException {
        assertEquals(List.of(), cache().list());
    }

    /** A folder held by a running program must stay whole, not lose half of its files. */
    @Test
    void aHeldFolderStaysWhole() throws IOException {
        assumeTrue(System.getProperty("os.name").startsWith("Windows"));
        Path eula = file("servers/fabric-a/eula.txt", "# JarProbe");
        Path held = file("servers/fabric-a/server.jar", "x");
        DownloadCache.Item item = cache().list().get(0);
        try (FileInputStream lock = new FileInputStream(held.toFile())) {
            assertThrows(IOException.class, () -> cache().delete(item));
        }
        assertTrue(Files.exists(eula) && Files.exists(held));
        assertEquals(List.of(item), cache().list());
    }

    /** Java takes a Windows junction for a folder: the deletion must not go through it into the user's files. */
    @Test
    void aJunctionIsRemovedButItsTargetStays() throws Exception {
        assumeTrue(System.getProperty("os.name").startsWith("Windows"));
        Path mine = file("mine/world.dat", "precious");
        Path eula = file("servers/fabric-a/eula.txt", "# JarProbe");
        Path link = temp.resolve("servers/fabric-a/world");
        Process process = new ProcessBuilder("cmd", "/c", "mklink", "/J", link.toString(), mine.getParent().toString())
                .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
        assertEquals(0, process.waitFor());
        assertTrue(Files.exists(link.resolve("world.dat")));

        DownloadCache.Item item = cache().list().get(0);
        assertEquals(Files.size(eula), item.bytes());
        cache().delete(item);
        assertFalse(Files.exists(temp.resolve("servers/fabric-a")));
        assertEquals("precious", Files.readString(mine));
    }
}
