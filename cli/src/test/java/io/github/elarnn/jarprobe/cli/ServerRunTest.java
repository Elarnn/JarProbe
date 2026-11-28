/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli;

import io.github.elarnn.jarprobe.cli.loader.LoaderType;
import io.github.elarnn.jarprobe.cli.loader.fixtures.FakeCrashingServer;
import io.github.elarnn.jarprobe.cli.loader.fixtures.FakeServer;
import io.github.elarnn.jarprobe.cli.loader.fixtures.TestJars;
import io.github.elarnn.jarprobe.core.Category;
import io.github.elarnn.jarprobe.core.Finding;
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
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Stage 17: Scan runs a mod inside a copy of the loader server, given explicitly (17a) or chosen from the library of
 * templates by the mod's requirements (17b). There is no real Minecraft in the project, so the templates here are
 * FakeServer under the names a real installer gives (see FabricEnvironmentTest): it runs the mod from mods/, prints
 * the ready line of a real server and waits for "stop". The library is always a temp folder of the test, never
 * ~/.jarprobe/servers.
 */
class ServerRunTest {

    private static final Path SAMPLES_DIR = Path.of(System.getProperty("jarprobe.samplesDir"));
    private static final Duration TIMEOUT = Duration.ofSeconds(60);

    @TempDir
    Path tempDir;

    @Test
    void fabricModRunsInACopyOfTheFabricTemplate() throws Exception {
        Path template = fabricTemplate(true);
        List<String> templateBefore = listing(template);
        Path workRoot = Files.createDirectories(tempDir.resolve("runs"));

        ScanReport report = Scan.run(SAMPLES_DIR.resolve("fabric-mod-sample.jar"), serverOptions(workRoot, template));

        ScanReport.ServerMode server = report.run().server();
        assertNotNull(server);
        assertFalse(server.fellBack(), server.fallbackReason());
        assertEquals("Fabric", server.loader());
        assertTrue(server.ready(), "сервер не дошёл до строки готовности");
        assertTrue(report.run().executed());
        assertFalse(report.run().timedOut());
        assertTrue(report.run().ranOnServer());
        // The mod was called by its loader: the run verified it, there is no "verified nothing" notice.
        assertNull(report.unverified());

        Finding network = only(dynamicFindings(report), Category.NETWORK);
        assertEquals("io.github.elarnn.jarprobe.samples.fabricmod.FabricModInit", network.className());
        assertEquals("onInitialize", network.methodName());

        // The template is neither changed nor run; the copy is gone, the console stays in the run folder.
        assertEquals(templateBefore, listing(template));
        Path runDir = Path.of(report.run().workDir());
        try (Stream<Path> files = Files.list(runDir)) {
            assertTrue(files.noneMatch(p -> p.getFileName().toString().startsWith("jarprobe-server-")),
                    "копия сервера не удалена");
        }
        assertTrue(Files.readString(runDir.resolve("output.log")).contains("Done ("));

        String text = TextReport.render(report);
        assertTrue(text.contains(ScanReport.ServerMode.title()), text);
        assertTrue(text.contains(ScanReport.ServerMode.vmReminder()), text);
        assertTrue(HtmlReport.render(report).contains(ScanReport.ServerMode.title()));
    }

    @Test
    void aServerThatNeverListedTheModIsNotTakenForAVerifiedRun() throws Exception {
        Path template = fabricTemplate(true);
        Files.writeString(template.resolve("unlisted.marker"), "");

        ScanReport report = Scan.run(SAMPLES_DIR.resolve("fabric-mod-sample.jar"),
                serverOptions(Files.createDirectories(tempDir.resolve("runs")), template));

        assertTrue(report.run().server().ready());
        assertNotNull(report.unverified(), "сервер не загрузил мод, а отчёт выглядит проверенным");
        assertEquals(ScanReport.UnverifiedMod.notLoadedTitle(), report.unverified().title());
        assertTrue(report.unverified().reason().contains("jarprobe-fabric-sample"), report.unverified().reason());
        assertTrue(TextReport.render(report).contains(ScanReport.UnverifiedMod.notLoadedTitle()));
    }

    @Test
    void aServerThatDiesAtTheStartShowsWhatItSaidInTheReport() throws Exception {
        Path template = crashingTemplate(null);

        ScanReport report = Scan.run(SAMPLES_DIR.resolve("fabric-mod-sample.jar"),
                serverOptions(Files.createDirectories(tempDir.resolve("runs")), template));

        ScanReport.ServerMode server = report.run().server();
        assertFalse(server.fellBack(), server.fallbackReason());
        assertFalse(server.ready());
        assertEquals(1, report.run().exitCode());
        // The reason is in the report itself: it does not depend on the run folder being around.
        assertTrue(server.console().contains("Incompatible mod set!"), server.console());
        String text = TextReport.render(report);
        assertTrue(text.contains("Что сказал сервер перед остановкой"), text);
        assertTrue(text.contains("Incompatible mod set!"), text);
        assertTrue(HtmlReport.render(report).contains("Incompatible mod set!"));
    }

    @Test
    void whenTheConsoleIsEmptyTheLogOfTheServerItselfIsShown() throws Exception {
        Path template = crashingTemplate("crash-silent.txt");

        ScanReport report = Scan.run(SAMPLES_DIR.resolve("fabric-mod-sample.jar"),
                serverOptions(Files.createDirectories(tempDir.resolve("runs")), template));

        ScanReport.ServerMode server = report.run().server();
        assertFalse(server.ready());
        assertTrue(server.console().contains("Incompatible mod set!"), server.console());
        // The log of the server and its crash reports are kept in the run folder next to output.log.
        assertTrue(Files.readString(Path.of(report.run().workDir()).resolve("latest.log"))
                .contains("Incompatible mod set!"));
    }

    @Test
    void aServerThatSaidNothingIsSaidSoInTheReport() throws Exception {
        Path template = crashingTemplate("crash-mute.txt");

        ScanReport report = Scan.run(SAMPLES_DIR.resolve("fabric-mod-sample.jar"),
                serverOptions(Files.createDirectories(tempDir.resolve("runs")), template));

        ScanReport.ServerMode server = report.run().server();
        assertFalse(server.ready());
        assertTrue(server.console().contains("консоль сервера пуста, код выхода 1"), server.console());
    }

    @Test
    void forgeModRunsInACopyOfTheForgeTemplate() throws Exception {
        Path template = forgeTemplate();
        List<String> templateBefore = listing(template);

        ScanReport report = Scan.run(SAMPLES_DIR.resolve("forge-mod-sample.jar"),
                serverOptions(Files.createDirectories(tempDir.resolve("runs")), template));

        ScanReport.ServerMode server = report.run().server();
        assertFalse(server.fellBack(), server.fallbackReason());
        assertEquals("Forge", server.loader());
        assertTrue(server.ready(), "сервер не дошёл до строки готовности");
        Finding network = only(dynamicFindings(report), Category.NETWORK);
        assertEquals("io.github.elarnn.jarprobe.samples.forgemod.ForgeModInit", network.className());
        // The agent line went into the copy's user_jvm_args.txt, not into the template's.
        assertEquals(templateBefore, listing(template));
        assertFalse(Files.readString(template.resolve("user_jvm_args.txt")).contains("-javaagent"));
    }

    @Test
    void loaderMismatchFallsBackWithAWarning() throws Exception {
        Path template = fabricTemplate(true);

        ScanReport report = Scan.run(SAMPLES_DIR.resolve("forge-mod-sample.jar"),
                serverOptions(Files.createDirectories(tempDir.resolve("runs")), template));

        ScanReport.ServerMode server = report.run().server();
        assertTrue(server.fellBack());
        assertTrue(server.fallbackReason().contains("Мод для Forge, а шаблон — сервер Fabric"), server.fallbackReason());
        assertFalse(report.run().ranOnServer());
        assertTrue(report.reasons().get(0).startsWith(ScanReport.ServerMode.fallbackTitle()), report.reasons().toString());
        assertTrue(TextReport.render(report).contains(ScanReport.ServerMode.fallbackTitle()));
        assertFalse(Files.exists(template.resolve("mods")), "шаблон изменён");
    }

    @Test
    void withoutALibraryTheScanFallsBackAndPointsToTheOfficialSite() throws Exception {
        ScanReport report = Scan.run(SAMPLES_DIR.resolve("fabric-mod-sample.jar"),
                serverOptions(Files.createDirectories(tempDir.resolve("runs")), null));

        ScanReport.ServerMode server = report.run().server();
        assertTrue(server.fellBack());
        assertTrue(server.fallbackReason().startsWith("Нужен Fabric (версия загрузчика >=0.15.0), в библиотеке шаблонов"),
                server.fallbackReason());
        assertTrue(server.fallbackReason().contains("папки библиотеки нет"), server.fallbackReason());
        assertEquals(LoaderType.FABRIC.officialSite(), server.officialSite());
        // The fallback is the ordinary run: the sample has a Main-Class and still ran under java -jar.
        assertTrue(report.run().executed());
    }

    @Test
    void theNewestFittingTemplateOfTheLibraryIsRunOnTheJavaItNeeds() throws Exception {
        Path library = Files.createDirectories(tempDir.resolve("servers"));
        // Known by its contents, not by its name: the installer's libraries name both versions.
        Path chosen = libraryTemplate(library, "my-fabric", true);
        Files.createDirectories(chosen.resolve("libraries/net/fabricmc/intermediary/1.21.1"));
        Files.createDirectories(chosen.resolve("libraries/net/fabricmc/fabric-loader/0.16.9"));
        libraryTemplate(library, "fabric-1.21-0.16.0", false);
        libraryTemplate(library, "fabric-1.21.3-0.16.9", false);
        libraryTemplate(library, "fabric-1.20.4-0.15.11", false);
        libraryTemplate(library, "fabric-1.21.1-0.14.21", false);
        List<String> templateBefore = listing(chosen);
        Path mod = fabricMod("\">=1.20.6 <1.21.2\"");

        ScanReport report = Scan.run(mod, serverOptions(Files.createDirectories(tempDir.resolve("runs")), null, library));

        ScanReport.ServerMode server = report.run().server();
        assertFalse(server.fellBack(), server.fallbackReason());
        assertEquals(chosen.toAbsolutePath().toString(), server.template());
        assertEquals("1.21.1", server.minecraft());
        assertEquals("0.16.9", server.loaderVersion());
        // Minecraft 1.21.1 needs Java 21 or newer; the test JVM itself is one.
        assertTrue(server.java().matches("Java (2[1-9]|[3-9]\\d) \\(.*"), server.java());
        assertTrue(server.choice().contains("«my-fabric»"), server.choice());
        assertTrue(server.choice().contains("подошло 2 из 5 шаблонов Fabric, взят самый новый"), server.choice());
        assertTrue(server.choice().contains(">=1.20.6 <1.21.2"), server.choice());
        assertNull(server.officialSite());
        assertTrue(server.ready(), "сервер не дошёл до строки готовности");
        assertEquals(1, dynamicFindings(report).stream().filter(f -> f.category() == Category.NETWORK).count());
        assertEquals(templateBefore, listing(chosen));
        String text = TextReport.render(report);
        assertTrue(text.contains("Fabric 0.16.9 для Minecraft 1.21.1"), text);
    }

    @Test
    void withoutAFittingTemplateTheReportSaysWhatToDownload() throws Exception {
        Path library = Files.createDirectories(tempDir.resolve("servers"));
        libraryTemplate(library, "fabric-1.21.1-0.16.9", true);

        ScanReport report = Scan.run(fabricMod("\"~1.20.1\""),
                serverOptions(Files.createDirectories(tempDir.resolve("runs")), null, library));

        ScanReport.ServerMode server = report.run().server();
        assertTrue(server.fellBack());
        assertTrue(server.fallbackReason().startsWith("Нужен Fabric для Minecraft ~1.20.1"), server.fallbackReason());
        assertTrue(server.fallbackReason().contains("есть: Fabric 0.16.9 для Minecraft 1.21.1"), server.fallbackReason());
        assertEquals(LoaderType.FABRIC.officialSite(), server.officialSite());
        assertTrue(TextReport.render(report).contains("Установщик сервера: " + LoaderType.FABRIC.officialSite()));
        assertTrue(HtmlReport.render(report).contains("href=\"" + LoaderType.FABRIC.officialSite() + "\""));
        assertFalse(Files.exists(library.resolve("fabric-1.21.1-0.16.9/mods")), "шаблон изменён");
    }

    @Test
    void aServerThatNeedsJavaOlderThanTheAgentIsNotRun() throws Exception {
        Path library = Files.createDirectories(tempDir.resolve("servers"));
        libraryTemplate(library, "fabric-1.16.5-0.15.11", true);

        ScanReport report = Scan.run(fabricMod("\"1.16.5\""),
                serverOptions(Files.createDirectories(tempDir.resolve("runs")), null, library));

        ScanReport.ServerMode server = report.run().server();
        assertTrue(server.fellBack());
        assertTrue(server.fallbackReason().contains("Java 8 или 11"), server.fallbackReason());
        assertTrue(server.fallbackReason().contains("агент JarProbe загружается только в Java 17"),
                server.fallbackReason());
    }

    @Test
    void anExplicitTemplateOfAnotherMinecraftFallsBack() throws Exception {
        Path template = libraryTemplate(tempDir, "fabric-1.20.4-0.15.11", true);

        ScanReport report = Scan.run(fabricMod("\"~1.21\""),
                serverOptions(Files.createDirectories(tempDir.resolve("runs")), template));

        ScanReport.ServerMode server = report.run().server();
        assertTrue(server.fellBack());
        assertTrue(server.fallbackReason().contains("Fabric 0.15.11 для Minecraft 1.20.4, а нужен Fabric для "
                + "Minecraft ~1.21"), server.fallbackReason());
        assertEquals(LoaderType.FABRIC.officialSite(), server.officialSite());
    }

    @Test
    void aTemplateWithoutAcceptedEulaIsNotRun() throws Exception {
        Path template = fabricTemplate(false);

        ScanReport report = Scan.run(SAMPLES_DIR.resolve("fabric-mod-sample.jar"),
                serverOptions(Files.createDirectories(tempDir.resolve("runs")), template));

        assertTrue(report.run().server().fellBack());
        assertTrue(report.run().server().fallbackReason().contains("eula=true"), report.run().server().fallbackReason());
    }

    @Test
    void aQuietModInTheFallbackIsStillUnverified() throws Exception {
        Path mod = tempDir.resolve("quiet-fabric-mod.jar");
        try (var out = new java.util.jar.JarOutputStream(Files.newOutputStream(mod))) {
            out.putNextEntry(new java.util.jar.JarEntry("fabric.mod.json"));
            out.write("{\"schemaVersion\":1,\"id\":\"quiet\",\"version\":\"1\"}".getBytes());
            out.closeEntry();
        }

        ScanReport report = Scan.run(mod, serverOptions(Files.createDirectories(tempDir.resolve("runs")), null));

        assertTrue(report.run().server().fellBack());
        assertNotNull(report.unverified(), "мод не запускался, а отчёт выглядит проверенным");
        assertEquals(Verdict.REVIEW, report.verdict());
    }

    /** The library is an empty folder of the test: the real ~/.jarprobe/servers is never looked at. */
    private Scan.Options serverOptions(Path workRoot, Path template) {
        return serverOptions(workRoot, template, tempDir.resolve("no-library"));
    }

    private static Scan.Options serverOptions(Path workRoot, Path template, Path library) {
        return new Scan.Options(TIMEOUT, false, workRoot, false, true, template, library);
    }

    /** A Fabric server in the library; only the runnable one is FakeServer, the others are never started. */
    private static Path libraryTemplate(Path library, String name, boolean runnable) throws IOException {
        Path template = Files.createDirectories(library.resolve(name));
        if (runnable) {
            TestJars.writeRunnableJar(template.resolve("fabric-server-launch.jar"), FakeServer.class);
        } else {
            Files.writeString(template.resolve("fabric-server-launch.jar"), "not started");
        }
        Files.writeString(template.resolve("eula.txt"), "eula=true" + System.lineSeparator());
        return template;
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

    /** fabric-server-launch.jar is FakeServer, as fabric-installer.jar names the real launcher. */
    private Path fabricTemplate(boolean eula) throws IOException {
        Path template = Files.createDirectories(tempDir.resolve("fabric-template"));
        TestJars.writeRunnableJar(template.resolve("fabric-server-launch.jar"), FakeServer.class);
        Files.writeString(template.resolve("eula.txt"), "eula=" + eula + System.lineSeparator());
        return template;
    }

    /** A Fabric template whose server dies at the start; the marker file picks how much it says (see the server). */
    private Path crashingTemplate(String marker) throws IOException {
        Path template = Files.createDirectories(tempDir.resolve("crashing-template"));
        TestJars.writeRunnableJar(template.resolve("fabric-server-launch.jar"), FakeCrashingServer.class);
        Files.writeString(template.resolve("eula.txt"), "eula=true" + System.lineSeparator());
        if (marker != null) {
            Files.writeString(template.resolve(marker), "");
        }
        return template;
    }

    /** run.bat/run.sh + user_jvm_args.txt + libraries/net/minecraftforge, like a prepared Forge 1.17+. */
    private Path forgeTemplate() throws IOException {
        Path template = Files.createDirectories(tempDir.resolve("forge-template"));
        Files.createDirectories(template.resolve("libraries/net/minecraftforge"));
        TestJars.writeRunnableJar(template.resolve("fake-forge-server.jar"), FakeServer.class);
        Files.writeString(template.resolve("user_jvm_args.txt"), "# user_jvm_args.txt" + System.lineSeparator());
        Files.writeString(template.resolve("eula.txt"), "eula=true" + System.lineSeparator());
        String java = JavaExecutable.path();
        Files.writeString(template.resolve("run.bat"), "@echo off" + System.lineSeparator()
                + "\"" + java + "\" @user_jvm_args.txt -jar fake-forge-server.jar %*" + System.lineSeparator());
        Files.writeString(template.resolve("run.sh"), "#!/bin/sh" + System.lineSeparator()
                + "\"" + java + "\" @user_jvm_args.txt -jar fake-forge-server.jar \"$@\"" + System.lineSeparator());
        return template;
    }

    private static List<String> listing(Path dir) throws IOException {
        try (Stream<Path> paths = Files.walk(dir)) {
            return paths.map(p -> dir.relativize(p).toString().toLowerCase(Locale.ROOT)).sorted().toList();
        }
    }

    private static List<Finding> dynamicFindings(ScanReport report) {
        List<Finding> all = new ArrayList<>(report.dynamicOnly());
        report.confirmed().forEach(c -> all.addAll(c.dynamicFindings()));
        return all;
    }

    private static Finding only(List<Finding> findings, Category category) {
        List<Finding> matching = findings.stream().filter(f -> f.category() == category).toList();
        assertEquals(1, matching.size(), findings.toString());
        return matching.get(0);
    }
}
