/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli;

import io.github.elarnn.jarprobe.cli.loader.LoaderType;
import io.github.elarnn.jarprobe.cli.loader.fixtures.FakeInstaller;
import io.github.elarnn.jarprobe.cli.loader.fixtures.FakeServer;
import io.github.elarnn.jarprobe.cli.loader.fixtures.TestJars;
import io.github.elarnn.jarprobe.cli.loader.install.FakeSource;
import io.github.elarnn.jarprobe.cli.loader.install.ServerInstaller;
import io.github.elarnn.jarprobe.core.Category;
import io.github.elarnn.jarprobe.core.Finding;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Stage 17c end to end: the library of templates is empty, so JarProbe installs the server itself and runs the mod
 * on it - and only when the user allowed both the install and the Minecraft EULA. Without that consent the scan
 * falls back to the ordinary run, as before.
 *
 * The official lists and the installer are replaced by {@link FakeSource} on localhost with {@link FakeInstaller}:
 * there is no network here and no real Minecraft, and the library is a temp folder of the test.
 */
class ServerInstallTest {

    private static final Path SAMPLES_DIR = Path.of(System.getProperty("jarprobe.samplesDir"));
    private static final Duration TIMEOUT = Duration.ofSeconds(120);
    private static final String FABRIC_INSTALLER = "/fabric/fabric-installer-1.0.1.jar";

    @TempDir
    Path tempDir;

    private FakeSource source;
    private ServerInstaller installer;
    private Path library;

    @BeforeEach
    void start() throws IOException {
        source = new FakeSource();
        source.fillLists();
        Path jar = tempDir.resolve("fake-installer.jar");
        TestJars.writeRunnableJar(jar, FakeInstaller.class, FakeServer.class);
        source.put(FABRIC_INSTALLER, Files.readAllBytes(jar));
        installer = new ServerInstaller(source.sources());
        library = Files.createDirectories(tempDir.resolve("servers"));
    }

    @AfterEach
    void stop() {
        source.close();
    }

    @Test
    void withConsentTheServerIsInstalledAndTheModRunsOnIt() throws Exception {
        Path mod = fabricMod("\">=1.20.6 <1.21.2\"");
        Set<Scan.Phase> phases = EnumSet.noneOf(Scan.Phase.class);
        List<String> details = new ArrayList<>();

        ScanReport report = Scan.run(mod, options(true, true), phases::add, details::add, installer);

        ScanReport.ServerMode server = report.run().server();
        assertFalse(server.fellBack(), server.fallbackReason());
        assertEquals("Fabric", server.loader());
        assertEquals("1.21.1", server.minecraft());
        assertEquals("0.16.9", server.loaderVersion());
        assertTrue(server.ready(), "сервер не дошёл до строки готовности");
        assertTrue(report.run().ranOnServer());
        // The report says where the template came from, with the host it was downloaded from.
        assertTrue(server.choice().startsWith("Шаблон установлен автоматически по согласию пользователя"),
                server.choice());
        assertTrue(server.choice().contains(source.uri("/").getHost()), server.choice());

        // The mod really ran under its loader: the finding is in its entrypoint.
        Finding network = only(report, Category.NETWORK);
        assertEquals("io.github.elarnn.jarprobe.samples.fabricmod.FabricModInit", network.className());

        // The installed server stays in the library, with the eula.txt the user agreed to.
        Path template = library.resolve("fabric-1.21.1-0.16.9");
        assertEquals(template.toAbsolutePath().toString(), server.template());
        assertTrue(Files.readString(template.resolve("eula.txt")).contains("eula=true"));
        assertTrue(Files.isRegularFile(template.resolve(ServerInstaller.LOG)));
        assertEquals(List.of("fabric-1.21.1-0.16.9"), listing(library));

        // The window and the console are told about the install as a step of its own.
        assertTrue(phases.contains(Scan.Phase.SERVER_INSTALL), phases.toString());
        String said = String.join("\n", details);
        assertTrue(said.contains("Смотрю официальные списки версий Fabric"), said);
        assertTrue(said.contains("Скачиваю установщик Fabric"), said);
    }

    @Test
    void withoutTheFlagNothingIsDownloadedAndTheReportSaysHowToAllowIt() throws Exception {
        ScanReport report = Scan.run(fabricMod("\">=1.20.6 <1.21.2\""), options(false, false),
                phase -> { }, detail -> { }, installer);

        ScanReport.ServerMode server = report.run().server();
        assertTrue(server.fellBack());
        assertTrue(server.fallbackReason().contains("--install-server --accept-minecraft-eula"),
                server.fallbackReason());
        assertEquals(LoaderType.FABRIC.officialSite(), server.officialSite());
        assertEquals(List.of(), listing(library), "библиотека изменена без согласия пользователя");
    }

    @Test
    void withoutTheAcceptedEulaNothingIsDownloadedEither() throws Exception {
        ScanReport report = Scan.run(fabricMod("\">=1.20.6 <1.21.2\""), options(true, false),
                phase -> { }, detail -> { }, installer);

        ScanReport.ServerMode server = report.run().server();
        assertTrue(server.fellBack());
        assertTrue(server.fallbackReason().contains("лицензия Minecraft (EULA) не принята"), server.fallbackReason());
        assertEquals(List.of(), listing(library), "что-то скачано без принятой лицензии");
    }

    @Test
    void whenTheOfficialListsHaveNothingFittingTheScanFallsBack() throws Exception {
        ScanReport report = Scan.run(fabricMod("\"~1.19.2\""), options(true, true),
                phase -> { }, detail -> { }, installer);

        ScanReport.ServerMode server = report.run().server();
        assertTrue(server.fellBack());
        assertTrue(server.fallbackReason().contains("В официальных списках версий нет сервера Fabric"),
                server.fallbackReason());
        assertEquals(List.of(), listing(library));
        // A fallback report never looks clean: the run under the loader did not happen.
        assertTrue(report.reasons().get(0).startsWith(ScanReport.ServerMode.fallbackTitle()), report.reasons().toString());
    }

    @Test
    void aFailedInstallFallsBackAndLeavesNothingBehind() throws Exception {
        // The installer ends with an error: the half-installed server must not stay in the library.
        Files.writeString(library.resolve("fail-install.txt"), "", StandardCharsets.UTF_8);

        ScanReport report = Scan.run(fabricMod("\">=1.20.6 <1.21.2\""), options(true, true),
                phase -> { }, detail -> { }, installer);

        ScanReport.ServerMode server = report.run().server();
        assertTrue(server.fellBack());
        assertTrue(server.fallbackReason().contains("Автоматическая установка не удалась"), server.fallbackReason());
        assertEquals(LoaderType.FABRIC.officialSite(), server.officialSite());
        assertEquals(List.of("fail-install.txt"), listing(library));
        assertTrue(TextReport.render(report).contains(ScanReport.ServerMode.fallbackTitle()));
    }

    private Scan.Options options(boolean installServer, boolean eulaAccepted) throws IOException {
        return new Scan.Options(TIMEOUT, false, Files.createDirectories(tempDir.resolve("runs")), false, true,
                null, library, installServer, eulaAccepted);
    }

    /** fabric-mod-sample.jar with the given depends.minecraft (a JSON value) in its fabric.mod.json. */
    private Path fabricMod(String minecraft) throws IOException {
        Path mod = tempDir.resolve("fabric-mod-" + Integer.toHexString(minecraft.hashCode()) + ".jar");
        String metadata = "{\"schemaVersion\": 1, \"id\": \"jarprobe-fabric-sample\", \"version\": \"1.0.0\", "
                + "\"entrypoints\": {\"main\": "
                + "[\"io.github.elarnn.jarprobe.samples.fabricmod.FabricModInit::onInitialize\"]}, "
                + "\"depends\": {\"fabricloader\": \">=0.15.0\", \"minecraft\": " + minecraft + "}}";
        try (ZipFile sample = new ZipFile(SAMPLES_DIR.resolve("fabric-mod-sample.jar").toFile());
             OutputStream file = Files.newOutputStream(mod);
             ZipOutputStream out = new ZipOutputStream(file)) {
            for (ZipEntry entry : sample.stream().toList()) {
                out.putNextEntry(new ZipEntry(entry.getName()));
                if (entry.getName().equals("fabric.mod.json")) {
                    out.write(metadata.getBytes(StandardCharsets.UTF_8));
                } else {
                    try (InputStream in = sample.getInputStream(entry)) {
                        in.transferTo(out);
                    }
                }
                out.closeEntry();
            }
        }
        return mod;
    }

    private static List<String> listing(Path dir) throws IOException {
        try (Stream<Path> children = Files.list(dir)) {
            return children.map(child -> child.getFileName().toString()).sorted().toList();
        }
    }

    private static Finding only(ScanReport report, Category category) {
        List<Finding> all = new ArrayList<>(report.dynamicOnly());
        report.confirmed().forEach(confirmed -> all.addAll(confirmed.dynamicFindings()));
        List<Finding> matching = all.stream().filter(finding -> finding.category() == category).toList();
        assertEquals(1, matching.size(), all.toString());
        return matching.get(0);
    }
}
