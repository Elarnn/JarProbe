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
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.jar.JarOutputStream;
import static org.junit.jupiter.api.Assertions.*;

class BatchScanTest {
    @TempDir Path temp;

    @Test void recursiveStaticScanRetainsErrorsAndSkipsDuplicates() throws Exception {
        Path jar = Files.createDirectories(temp.resolve("nested")).resolve("ok.JAR");
        try (var zip = new JarOutputStream(Files.newOutputStream(jar))) { zip.finish(); }
        Files.writeString(temp.resolve("broken.jar"),"bad zip");
        Files.writeString(temp.resolve("ignore.txt"),"abc");
        List<Integer> progress = new ArrayList<>();
        var rows = BatchScan.run(List.of(temp,jar),false,(done,total)->progress.add(done));
        assertEquals(List.of(0,1,2),progress);
        assertEquals(2,rows.size());
        assertFalse(rows.getFirst().report().run().executed());
        assertEquals("NOT_RUN",rows.getFirst().report().identification().execution());
        assertNotNull(rows.getLast().error());
        assertThrows(IOException.class,()->BatchScan.write(rows,jar));
        var json = temp.resolve("batch.json");
        BatchScan.write(rows,json);
        assertTrue(Files.readString(json).contains("identification"));
    }

    @Test void emptyFolder() {
        assertThrows(IOException.class,()->BatchScan.run(List.of(temp),false,(a,b)->{}));
    }

    @Test void interruptStopsBatch() throws Exception {
        Files.writeString(temp.resolve("one.jar"),"broken");
        try {
            assertThrows(InterruptedException.class,()->BatchScan.run(List.of(temp),false,(a,b)->Thread.currentThread().interrupt()));
        } finally { Thread.interrupted(); }
    }
}
