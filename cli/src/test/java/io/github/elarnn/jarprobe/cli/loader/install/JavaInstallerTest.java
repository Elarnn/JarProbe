/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli.loader.install;

import io.github.elarnn.jarprobe.cli.loader.JavaRuntimes;
import io.github.elarnn.jarprobe.cli.loader.LoaderType;
import io.github.elarnn.jarprobe.cli.loader.ModRequirements;
import io.github.elarnn.jarprobe.cli.loader.Version;
import io.github.elarnn.jarprobe.cli.loader.VersionRange;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import java.util.zip.GZIPOutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Stage 17d: JarProbe downloads a Java for the server when the machine has none that fits. As with the server itself
 * there is no real network and no real Java here: the Adoptium API and the archives are fakes on localhost made by the
 * test, and the folder of the downloaded Javas is always a temp folder, never ~/.jarprobe/java.
 */
class JavaInstallerTest {

    private static final String RELEASE = "jdk-21.0.13+9";

    @TempDir
    Path tempDir;

    private FakeSource source;
    private Path javaDir;

    @BeforeEach
    void start() throws IOException {
        source = new FakeSource();
        source.fillLists();
        javaDir = tempDir.resolve("java");
    }

    @AfterEach
    void stop() {
        source.close();
    }

    @Test
    void theApiAnswerBecomesAPlanTheUserCanReadBeforeAgreeing() throws Exception {
        byte[] zip = zip("jdk-21.0.13+9-jre/");
        publish(21, "OpenJDK21U-jre_x64_windows_hotspot_21.0.13_9.zip", zip, sha256(zip));

        JavaDownload plan = new JavaInstaller(source.sourcesWithJava()).plan(21, javaDir).orElseThrow();

        assertEquals(21, plan.major());
        assertEquals(zip.length, plan.bytes());
        assertEquals(sha256(zip), plan.sha256());
        assertEquals(javaDir.resolve("21"), plan.target());
        assertEquals(source.uri("/adoptium/files/OpenJDK21U-jre_x64_windows_hotspot_21.0.13_9.zip"), plan.archive());
        String line = plan.line();
        assertTrue(line.contains(RELEASE) && line.contains(plan.archive().toString()) && line.contains("sha256")
                && line.contains(javaDir.resolve("21").toAbsolutePath().toString()), line);
        // Only a question so far: nothing is downloaded or created.
        assertFalse(Files.exists(javaDir));
    }

    @Test
    void withoutASourceOfJavaBuildsNothingIsOffered() throws Exception {
        assertEquals(Optional.empty(), new JavaInstaller(source.sources()).plan(21, javaDir));
    }

    @Test
    void aVersionTheApiDoesNotKnowGivesNoPlan() throws Exception {
        assertEquals(Optional.empty(), new JavaInstaller(source.sourcesWithJava()).plan(25, javaDir));
    }

    @Test
    void aBuildWithoutAProperChecksumIsNotOffered() throws Exception {
        byte[] zip = zip("jdk-21.0.13+9-jre/");
        publish(21, "OpenJDK21U-jre_x64_windows_hotspot_21.0.13_9.zip", zip, "not-a-checksum");

        assertEquals(Optional.empty(), new JavaInstaller(source.sourcesWithJava()).plan(21, javaDir));
    }

    @Test
    void aZipIsUnpackedWithoutItsTopFolderAndTheJavaIsFound() throws Exception {
        byte[] zip = zip("jdk-21.0.13+9-jre/");
        publish(21, "OpenJDK21U-jre_x64_windows_hotspot_21.0.13_9.zip", zip, sha256(zip));
        JavaInstaller installer = new JavaInstaller(source.sourcesWithJava());
        JavaDownload plan = installer.plan(21, javaDir).orElseThrow();
        List<String> progress = new ArrayList<>();

        Path home = installer.install(plan, progress::add);

        assertEquals(javaDir.resolve("21"), home);
        assertTrue(Files.isRegularFile(home.resolve("release")));
        assertTrue(Files.isRegularFile(JavaRuntimes.executable(home)));
        assertTrue(JavaInstaller.installed(plan));
        // The archive and the aside folder are gone; only the Java stays.
        assertEquals(List.of("21"), listing(javaDir));
        assertTrue(String.join("\n", progress).contains("Распаковываю Java 21"), progress.toString());
        // The next scan finds it like any other installation.
        JavaRuntimes found = JavaRuntimes.discover(javaDir);
        assertTrue(found.installs().stream().anyMatch(install -> install.home().equals(home) && install.major() == 21),
                found.installs().toString());
    }

    @Test
    void aTarGzIsUnpackedToo() throws Exception {
        byte[] tar = tarGz("jdk-21.0.13+9-jre/");
        publish(21, "OpenJDK21U-jre_x64_linux_hotspot_21.0.13_9.tar.gz", tar, sha256(tar));
        JavaInstaller installer = new JavaInstaller(source.sourcesWithJava());
        JavaDownload plan = installer.plan(21, javaDir).orElseThrow();

        Path home = installer.install(plan, step -> { });

        assertEquals("JAVA_VERSION=\"21.0.13\"", Files.readString(home.resolve("release")).strip());
        assertTrue(Files.isRegularFile(JavaRuntimes.executable(home)));
        assertEquals(List.of("21"), listing(javaDir));
    }

    @Test
    void anArchiveWithAWrongChecksumIsNotUnpacked() throws Exception {
        byte[] zip = zip("jdk-21.0.13+9-jre/");
        publish(21, "OpenJDK21U-jre_x64_windows_hotspot_21.0.13_9.zip", zip, "0".repeat(64));
        JavaInstaller installer = new JavaInstaller(source.sourcesWithJava());
        JavaDownload plan = installer.plan(21, javaDir).orElseThrow();

        IOException failed = assertThrows(IOException.class, () -> installer.install(plan, step -> { }));

        assertTrue(failed.getMessage().contains("не совпал с опубликованной контрольной суммой"), failed.getMessage());
        assertEquals(List.of(), listing(javaDir));
    }

    @Test
    void anArchiveThatWritesOutsideItsFolderIsRefused() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream out = new ZipOutputStream(bytes)) {
            out.putNextEntry(new ZipEntry("jdk/../../evil.txt"));
            out.write("x".getBytes(StandardCharsets.UTF_8));
            out.closeEntry();
        }
        byte[] zip = bytes.toByteArray();
        publish(21, "OpenJDK21U-jre_x64_windows_hotspot_21.0.13_9.zip", zip, sha256(zip));
        JavaInstaller installer = new JavaInstaller(source.sourcesWithJava());
        JavaDownload plan = installer.plan(21, javaDir).orElseThrow();

        IOException failed = assertThrows(IOException.class, () -> installer.install(plan, step -> { }));

        assertTrue(failed.getMessage().contains("за пределами"), failed.getMessage());
        assertEquals(List.of(), listing(javaDir));
        assertFalse(Files.exists(tempDir.resolve("evil.txt")));
        assertFalse(Files.exists(javaDir.resolve("evil.txt")));
    }

    @Test
    void anArchiveWithoutAJavaInsideIsRefused() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream out = new ZipOutputStream(bytes)) {
            out.putNextEntry(new ZipEntry("jdk/readme.txt"));
            out.write("not a java".getBytes(StandardCharsets.UTF_8));
            out.closeEntry();
        }
        byte[] zip = bytes.toByteArray();
        publish(21, "OpenJDK21U-jre_x64_windows_hotspot_21.0.13_9.zip", zip, sha256(zip));
        JavaInstaller installer = new JavaInstaller(source.sourcesWithJava());
        JavaDownload plan = installer.plan(21, javaDir).orElseThrow();

        IOException failed = assertThrows(IOException.class, () -> installer.install(plan, step -> { }));

        assertTrue(failed.getMessage().contains("нет Java"), failed.getMessage());
        assertEquals(List.of(), listing(javaDir));
    }

    @Test
    void anAddressOutsideTheOfficialHostsIsNeverDownloaded() throws Exception {
        byte[] zip = zip("jdk-21.0.13+9-jre/");
        String name = "OpenJDK21U-jre_x64_windows_hotspot_21.0.13_9.zip";
        // «localhost» is not the host of the list (it holds the IP only): the same as any foreign host.
        URI foreign = URI.create(source.uri("/adoptium/files/" + name).toString().replace("127.0.0.1", "localhost"));
        source.put("/adoptium/files/" + name, zip);
        source.put("/adoptium/21/hotspot", api(name, foreign.toString(), zip.length, sha256(zip)));
        JavaInstaller installer = new JavaInstaller(source.sourcesWithJava());
        JavaDownload plan = installer.plan(21, javaDir).orElseThrow();

        IOException refused = assertThrows(IOException.class, () -> installer.install(plan, step -> { }));

        assertTrue(refused.getMessage().contains("не входит в список официальных источников"), refused.getMessage());
        assertEquals(List.of(), listing(javaDir));
    }

    @Test
    void theServerInstallerOffersTheDownloadWhenNoJavaFits() throws Exception {
        byte[] zip = zip("jdk-21.0.13+9-jre/");
        publish(21, "OpenJDK21U-jre_x64_windows_hotspot_21.0.13_9.zip", zip, sha256(zip));
        source.put("/fabric/fabric-installer-1.0.1.jar", "installer");
        ServerInstaller installer = new ServerInstaller(source.sourcesWithJava(), javaDir);
        ModRequirements mod = new ModRequirements(LoaderType.FABRIC, requirement(">=1.20.4 <1.21.2"),
                requirement(">=0.15"), none(), null, null);

        InstallPlan plan = installer.plan(mod, tempDir.resolve("servers"), new JavaRuntimes(List.of(), null))
                .orElseThrow();

        assertEquals("1.21.1", plan.minecraft().toString());
        assertEquals(21, plan.javaMajor());
        assertEquals(javaDir.resolve("21"), plan.javaHome());
        assertEquals(source.uri("/adoptium/files/OpenJDK21U-jre_x64_windows_hotspot_21.0.13_9.zip"),
                plan.javaDownload().archive());
        String said = String.join("\n", plan.lines());
        assertTrue(said.contains("Подходящей Java на этом компьютере нет") && said.contains(RELEASE), said);
        assertTrue(plan.describe().contains("Java 21"), plan.describe());
        // A question only: no Java, no server.
        assertFalse(Files.exists(javaDir));
    }

    @Test
    void theJavaForAnExistingTemplateIsDownloadedAndFoundAfterwards() throws Exception {
        byte[] zip = zip("jdk-21.0.13+9-jre/");
        publish(21, "OpenJDK21U-jre_x64_windows_hotspot_21.0.13_9.zip", zip, sha256(zip));
        ServerInstaller installer = new ServerInstaller(source.sourcesWithJava(), javaDir);
        ModRequirements mod = new ModRequirements(LoaderType.FABRIC, requirement(">=1.21"), requirement(">=0.15"),
                none(), null, null);
        JavaRuntimes.Need need = JavaRuntimes.need(Version.of("1.21.1"));

        Path home = installer.installJava(need, mod, step -> { }).orElseThrow();

        assertEquals(javaDir.resolve("21"), home);
        assertEquals(21, JavaRuntimes.discover(installer.javaDir()).pick(need, null).orElseThrow().major());
    }

    @Test
    void theMajorsWorthDownloadingStartWithTheOneTheServerWasMadeFor() {
        assertEquals(List.of(21, 25), JavaRuntimes.downloadable(JavaRuntimes.need(Version.of("1.21.1")), null));
        assertEquals(List.of(17, 21, 25), JavaRuntimes.downloadable(JavaRuntimes.need(Version.of("1.18.2")), null));
        assertEquals(List.of(25), JavaRuntimes.downloadable(JavaRuntimes.need(Version.of("26.1")), null));
        // The mod's own java requirement narrows it.
        VersionRange only17 = VersionRange.fabric(List.of("17")).orElseThrow();
        assertEquals(List.of(17), JavaRuntimes.downloadable(JavaRuntimes.need(Version.of("1.18.2")), only17));
        // Java 8 is not downloaded: the agent does not load there.
        assertEquals(List.of(), JavaRuntimes.downloadable(JavaRuntimes.need(Version.of("1.12.2")), null));
    }

    @Test
    void theFolderOfDownloadedJavasIsReadLikeAnyOther() throws Exception {
        Path home = javaDir.resolve("17");
        Files.createDirectories(home.resolve("bin"));
        Files.writeString(home.resolve("release"), "JAVA_VERSION=\"17.0.9\"\n");
        Files.writeString(JavaRuntimes.executable(home), "");
        // macOS keeps the Java one level deeper.
        Path mac = javaDir.resolve("21").resolve("Contents").resolve("Home");
        Files.createDirectories(mac.resolve("bin"));
        Files.writeString(mac.resolve("release"), "JAVA_VERSION=\"21.0.2\"\n");
        Files.writeString(JavaRuntimes.executable(mac), "");

        JavaRuntimes found = JavaRuntimes.discover(javaDir);

        assertTrue(found.installs().stream().anyMatch(i -> i.home().equals(home) && i.major() == 17));
        assertTrue(found.installs().stream().anyMatch(i -> i.home().equals(mac) && i.major() == 21));
    }

    // ---- the fake Adoptium API and the archives ----

    private void publish(int major, String name, byte[] archive, String checksum) {
        source.put("/adoptium/files/" + name, archive);
        source.put("/adoptium/" + major + "/hotspot",
                api(name, source.uri("/adoptium/files/" + name).toString(), archive.length, checksum));
    }

    /** The answer of the API, with the fields of the real one that matter. */
    private static String api(String name, String link, long size, String checksum) {
        return """
                [{"binary": {"architecture": "x64", "image_type": "jre", "os": "windows",
                             "package": {"name": "%s", "link": "%s", "size": %d, "checksum": "%s",
                                         "checksum_link": "%s.sha256.txt"}},
                  "release_name": "%s", "vendor": "eclipse"}]""".formatted(name, link, size, checksum, link, RELEASE);
    }

    private static byte[] zip(String top) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream out = new ZipOutputStream(bytes)) {
            out.putNextEntry(new ZipEntry(top));
            out.closeEntry();
            out.putNextEntry(new ZipEntry(top + "release"));
            out.write("JAVA_VERSION=\"21.0.13\"\n".getBytes(StandardCharsets.UTF_8));
            out.closeEntry();
            out.putNextEntry(new ZipEntry(top + "bin/"));
            out.closeEntry();
            out.putNextEntry(new ZipEntry(top + "bin/" + JavaRuntimes.executable(Path.of("x")).getFileName()));
            out.write("not a real java".getBytes(StandardCharsets.UTF_8));
            out.closeEntry();
        }
        return bytes.toByteArray();
    }

    /** A tar.gz as the Linux build of Temurin: a folder, a file with the executable bit and a long name via pax. */
    private static byte[] tarGz(String top) throws IOException {
        ByteArrayOutputStream tar = new ByteArrayOutputStream();
        tarEntry(tar, top, '5', 0755, new byte[0]);
        tarEntry(tar, top + "release", '0', 0644, "JAVA_VERSION=\"21.0.13\"\n".getBytes(StandardCharsets.UTF_8));
        tarEntry(tar, top + "bin/", '5', 0755, new byte[0]);
        String name = top + "bin/" + JavaRuntimes.executable(Path.of("x")).getFileName();
        // The path travels in a pax header, the name in the ordinary header is a stub, as for long paths.
        byte[] pax = pax("path", name);
        tarEntry(tar, "PaxHeaders/stub", 'x', 0644, pax);
        tarEntry(tar, "stub", '0', 0755, "not a real java".getBytes(StandardCharsets.UTF_8));
        tar.write(new byte[1024]);
        ByteArrayOutputStream gz = new ByteArrayOutputStream();
        try (GZIPOutputStream out = new GZIPOutputStream(gz)) {
            out.write(tar.toByteArray());
        }
        return gz.toByteArray();
    }

    private static byte[] pax(String key, String value) {
        String body = " " + key + "=" + value + "\n";
        int length = body.getBytes(StandardCharsets.UTF_8).length;
        // The length counts its own digits.
        int total = length + String.valueOf(length).length();
        if (String.valueOf(total).length() != String.valueOf(length).length()) {
            total++;
        }
        return (total + body).getBytes(StandardCharsets.UTF_8);
    }

    private static void tarEntry(ByteArrayOutputStream out, String name, char type, int mode, byte[] content)
            throws IOException {
        byte[] header = new byte[512];
        put(header, 0, name);
        put(header, 100, String.format("%07o", mode));
        put(header, 108, "0000000");
        put(header, 116, "0000000");
        put(header, 124, String.format("%011o", content.length));
        put(header, 136, "00000000000");
        header[156] = (byte) type;
        put(header, 257, "ustar");
        // The checksum is counted with its own field read as spaces.
        for (int i = 148; i < 156; i++) {
            header[i] = ' ';
        }
        int sum = 0;
        for (byte b : header) {
            sum += b & 0xff;
        }
        put(header, 148, String.format("%06o", sum));
        header[154] = 0;
        header[155] = ' ';
        out.write(header);
        out.write(content);
        out.write(new byte[(512 - content.length % 512) % 512]);
    }

    private static void put(byte[] block, int offset, String text) {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        System.arraycopy(bytes, 0, block, offset, bytes.length);
    }

    private static String sha256(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    private static ModRequirements.Requirement requirement(String spec) {
        return new ModRequirements.Requirement(spec, VersionRange.fabric(List.of(spec)).orElse(null));
    }

    private static ModRequirements.Requirement none() {
        return new ModRequirements.Requirement(null, null);
    }

    private static List<String> listing(Path dir) throws IOException {
        if (!Files.exists(dir)) {
            return List.of();
        }
        try (Stream<Path> children = Files.list(dir)) {
            return children.map(child -> child.getFileName().toString()).sorted().toList();
        }
    }
}
