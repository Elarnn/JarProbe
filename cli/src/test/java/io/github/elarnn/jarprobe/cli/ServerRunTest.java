package io.github.elarnn.jarprobe.cli;

import io.github.elarnn.jarprobe.cli.loader.fixtures.FakeServer;
import io.github.elarnn.jarprobe.cli.loader.fixtures.TestJars;
import io.github.elarnn.jarprobe.core.Category;
import io.github.elarnn.jarprobe.core.Finding;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Stage 17a: Scan runs a mod inside a copy of the loader server. There is no real Minecraft in the project, so the
 * templates here are FakeServer under the names a real installer gives (see FabricEnvironmentTest): it runs the mod
 * from mods/, prints the ready line of a real server and waits for "stop".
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
        assertTrue(text.contains(ScanReport.ServerMode.TITLE), text);
        assertTrue(text.contains(ScanReport.ServerMode.VM_REMINDER), text);
        assertTrue(HtmlReport.render(report).contains(ScanReport.ServerMode.TITLE));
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
        assertTrue(report.reasons().get(0).startsWith(ScanReport.ServerMode.FALLBACK_TITLE), report.reasons().toString());
        assertTrue(TextReport.render(report).contains(ScanReport.ServerMode.FALLBACK_TITLE));
        assertFalse(Files.exists(template.resolve("mods")), "шаблон изменён");
    }

    @Test
    void withoutATemplateTheScanFallsBack() throws Exception {
        ScanReport report = Scan.run(SAMPLES_DIR.resolve("fabric-mod-sample.jar"),
                serverOptions(Files.createDirectories(tempDir.resolve("runs")), null));

        assertTrue(report.run().server().fellBack());
        assertTrue(report.run().server().fallbackReason().contains("Не задан шаблон сервера"),
                report.run().server().fallbackReason());
        // The fallback is the ordinary run: the sample has a Main-Class and still ran under java -jar.
        assertTrue(report.run().executed());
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

    private static Scan.Options serverOptions(Path workRoot, Path template) {
        return new Scan.Options(TIMEOUT, false, workRoot, false, true, template);
    }

    /** fabric-server-launch.jar is FakeServer, as fabric-installer.jar names the real launcher. */
    private Path fabricTemplate(boolean eula) throws IOException {
        Path template = Files.createDirectories(tempDir.resolve("fabric-template"));
        TestJars.writeRunnableJar(template.resolve("fabric-server-launch.jar"), FakeServer.class);
        Files.writeString(template.resolve("eula.txt"), "eula=" + eula + System.lineSeparator());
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
