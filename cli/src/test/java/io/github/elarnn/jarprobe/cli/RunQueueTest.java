/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli;

import io.github.elarnn.jarprobe.cli.RunQueue.Mode;
import io.github.elarnn.jarprobe.cli.RunQueue.Way;
import io.github.elarnn.jarprobe.cli.loader.fixtures.FakeInstaller;
import io.github.elarnn.jarprobe.cli.loader.fixtures.FakeServer;
import io.github.elarnn.jarprobe.cli.loader.fixtures.TestJars;
import io.github.elarnn.jarprobe.cli.loader.install.FakeSource;
import io.github.elarnn.jarprobe.cli.loader.install.ServerInstaller;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A folder of jars is run one by one: no network and no real Minecraft, see {@link ServerInstallTest}. */
class RunQueueTest {

    private static final Path SAMPLES_DIR = Path.of(System.getProperty("jarprobe.samplesDir"));
    private static final RunQueue.Clients NO_CLIENT = (jar, status) -> {
        throw new IOException("нет клиента");
    };

    @TempDir
    Path tempDir;

    private Path folder;
    private Path work;
    private Path library;

    /** An ordinary program that does nothing. */
    public static final class Quiet {
        public static void main(String[] args) {
            System.out.println("ok");
        }
    }

    @BeforeEach
    void fillFolder() throws IOException {
        folder = Files.createDirectories(tempDir.resolve("mods"));
        work = Files.createDirectories(tempDir.resolve("work"));
        library = Files.createDirectories(tempDir.resolve("servers"));
        TestJars.writeRunnableJar(folder.resolve("a-program.jar"), Quiet.class);
        writeJar(folder.resolve("b-client.jar"), "fabric.mod.json", "{\"schemaVersion\": 1, \"id\": \"only-client\", "
                + "\"version\": \"1.0.0\", \"environment\": \"client\", \"depends\": {\"minecraft\": \"1.21.1\"}}");
        writeJar(folder.resolve("c-library.jar"), "readme.txt", "library");
        Files.copy(SAMPLES_DIR.resolve("fabric-mod-sample.jar"), folder.resolve("d-server.jar"),
                StandardCopyOption.REPLACE_EXISTING);
        Files.writeString(folder.resolve("ignored.txt"), "text");
    }

    @Test
    void everyJarGetsTheWayThatSuitsIt() throws Exception {
        assertEquals(List.of(Way.PROGRAM, Way.CLIENT, Way.STATIC, Way.SERVER), ways(Mode.AUTO));
        assertEquals(List.of(Way.STATIC, Way.CLIENT, Way.STATIC, Way.CLIENT), ways(Mode.CLIENT));
        assertEquals(List.of(Way.STATIC, Way.STATIC, Way.STATIC, Way.SERVER), ways(Mode.SERVER));

        RunQueue.Plan plan = RunQueue.plan(List.of(folder), Mode.SERVER, true);
        assertEquals(1, plan.count(Way.SERVER));
        assertTrue(plan.needsMinecraft());
        // A jar that is not run says why.
        plan.items().forEach(item -> assertEquals(item.way() == Way.STATIC, item.note() != null, item.toString()));
        assertThrows(IOException.class, () -> RunQueue.plan(List.of(work), Mode.AUTO, true));
    }

    @Test
    void theJarsRunOneAfterAnotherAndAFailureDoesNotStopTheRest() throws Exception {
        try (FakeSource source = new FakeSource()) {
            source.fillLists();
            Path installer = tempDir.resolve("fake-installer.jar");
            TestJars.writeRunnableJar(installer, FakeInstaller.class, FakeServer.class);
            source.put("/fabric/fabric-installer-1.0.1.jar", Files.readAllBytes(installer));
            Recorder recorder = new Recorder();

            new RunQueue(options(), NO_CLIENT, new ServerInstaller(source.sources()))
                    .run(RunQueue.plan(List.of(folder), Mode.AUTO, true), recorder);

            assertEquals(List.of("a-program.jar", "b-client.jar", "c-library.jar", "d-server.jar"), recorder.started);
            assertEquals(recorder.started, List.copyOf(recorder.rows.keySet()));

            ScanReport program = recorder.rows.get("a-program.jar").report();
            assertTrue(program.run().executed());
            assertNull(program.run().workDir(), "папка спокойного запуска должна быть удалена");

            BatchScan.Row client = recorder.rows.get("b-client.jar");
            assertFalse(client.report().run().executed());
            assertTrue(client.error().contains("нет клиента"), client.error());

            BatchScan.Row lib = recorder.rows.get("c-library.jar");
            assertFalse(lib.report().run().executed());
            assertNotNull(lib.error());

            ScanReport server = recorder.rows.get("d-server.jar").report();
            assertTrue(server.run().ranOnServer(), String.valueOf(server.run().server()));
            assertTrue(server.run().server().ready());

            // Only the folders the reports point at stay.
            List<String> kept = recorder.rows.values().stream().map(row -> row.report().run().workDir())
                    .filter(dir -> dir != null).map(dir -> Path.of(dir).getFileName().toString()).sorted().toList();
            try (Stream<Path> left = Files.list(work)) {
                assertEquals(kept, left.map(dir -> dir.getFileName().toString()).sorted().toList());
            }
        }
    }

    @Test
    void theCancelStopsTheQueueAndKeepsWhatIsDone() throws Exception {
        Recorder recorder = new Recorder() {
            @Override
            public void finished(BatchScan.Row row) {
                super.finished(row);
                Thread.currentThread().interrupt();
            }
        };
        RunQueue.Plan plan = RunQueue.plan(List.of(folder), Mode.AUTO, true);
        try {
            assertThrows(InterruptedException.class,
                    () -> new RunQueue(options(), NO_CLIENT, ServerInstaller.official()).run(plan, recorder));
        } finally {
            Thread.interrupted();
        }
        assertEquals(List.of("a-program.jar"), List.copyOf(recorder.rows.keySet()));
    }

    private Scan.Options options() {
        return new Scan.Options(Duration.ofSeconds(120), false, work, false, null, library);
    }

    private List<Way> ways(Mode mode) throws Exception {
        return RunQueue.plan(List.of(folder), mode, true).items().stream().map(RunQueue.Item::way).toList();
    }

    private static void writeJar(Path jar, String entry, String text) throws IOException {
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(jar))) {
            out.putNextEntry(new ZipEntry(entry));
            out.write(text.getBytes(StandardCharsets.UTF_8));
            out.closeEntry();
        }
    }

    private static class Recorder implements RunQueue.Listener {
        final List<String> started = new ArrayList<>();
        final Map<String, BatchScan.Row> rows = new LinkedHashMap<>();

        @Override
        public void started(int index, Path file) {
            assertEquals(started.size(), index);
            started.add(file.getFileName().toString());
        }

        @Override
        public void step(String text) {
            assertFalse(text.isBlank());
        }

        @Override
        public void finished(BatchScan.Row row) {
            rows.put(Path.of(row.file()).getFileName().toString(), row);
        }
    }
}
