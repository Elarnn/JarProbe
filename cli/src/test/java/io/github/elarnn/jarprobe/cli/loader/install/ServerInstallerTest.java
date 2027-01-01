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
import io.github.elarnn.jarprobe.cli.loader.ServerTemplate;
import io.github.elarnn.jarprobe.cli.loader.Version;
import io.github.elarnn.jarprobe.cli.loader.VersionRange;
import io.github.elarnn.jarprobe.cli.loader.fixtures.FakeInstaller;
import io.github.elarnn.jarprobe.cli.loader.fixtures.FakeServer;
import io.github.elarnn.jarprobe.cli.loader.fixtures.TestJars;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Stage 17c: JarProbe installs a server template itself - but only after the user accepted the Minecraft EULA, only
 * from the official addresses, and only in such a way that a half-installed server never reaches the library.
 *
 * There is no real network and no real Minecraft here: the lists and the installer come from {@link FakeSource} on
 * localhost, and the "official installer" is {@link FakeInstaller}, which lays the folder out the same way but
 * downloads nothing. The library is always a temp folder of the test, never ~/.jarprobe/servers.
 */
class ServerInstallerTest {

    private static final String FABRIC_INSTALLER = "/fabric/fabric-installer-1.0.1.jar";
    private static final URI EULA = URI.create("https://example.invalid/eula");

    @TempDir
    Path tempDir;

    private FakeSource source;
    private ServerInstaller installer;
    private byte[] installerJar;
    private Path library;

    @BeforeEach
    void start() throws IOException {
        source = new FakeSource();
        source.fillLists();
        installer = new ServerInstaller(source.sources());
        Path jar = tempDir.resolve("fake-installer.jar");
        TestJars.writeRunnableJar(jar, FakeInstaller.class, FakeServer.class);
        installerJar = Files.readAllBytes(jar);
        source.put(FABRIC_INSTALLER, installerJar);
        library = Files.createDirectories(tempDir.resolve("servers"));
    }

    @AfterEach
    void stop() {
        source.close();
    }

    @Test
    void thePlanIsTheNewestStableVersionThatFitsTheMod() throws Exception {
        ModRequirements mod = fabricMod(">=1.20.4 <1.21.2", ">=0.15");

        InstallPlan plan = installer.plan(mod, library, javas("17.0.6", "21.0.2")).orElseThrow();

        assertEquals(LoaderType.FABRIC, plan.loader());
        assertEquals("1.21.1", plan.minecraft().toString());
        assertEquals("0.16.9", plan.loaderVersion().toString());
        assertEquals(source.uri(FABRIC_INSTALLER), plan.installer());
        assertEquals(installerJar.length, plan.installerBytes());
        assertEquals(library.resolve("fabric-1.21.1-0.16.9"), plan.target());
        assertEquals(21, plan.javaMajor());
        // Everything the user must see before they agree: what, from where, how much and where to.
        assertTrue(plan.lines().get(1).contains(source.uri(FABRIC_INSTALLER).toString()), plan.lines().toString());
        assertTrue(String.join("\n", plan.lines()).contains("принадлежит Mojang"), plan.lines().toString());
        assertTrue(String.join("\n", plan.lines()).contains(EULA.toString()), plan.lines().toString());
        // Nothing has been downloaded or created yet: a plan is only a question.
        assertEquals(List.of(), listing(library));
    }

    @Test
    void aModThatNamesOnlyItsOldestVersionGetsThatOne() throws Exception {
        // Such a mod rarely survives the newest Minecraft: it was built against the one it names.
        assertEquals("1.20.4", planned(null, null));
        // The file name and the Java of the classes know better.
        assertEquals("1.21.1", planned("1.21.1", null));
        assertEquals("1.21.1", planned(null, 21));
    }

    private String planned(String fileMinecraft, Integer classJava) throws Exception {
        ModRequirements mod = new ModRequirements(LoaderType.FABRIC, requirement(">=1.20.4"), requirement(">=0.15"),
                none(), fileMinecraft, classJava);
        return installer.plan(mod, library, javas("21.0.2")).orElseThrow().minecraft().toString();
    }

    @Test
    void aFabricServerGetsFabricApi() throws Exception {
        String api = "/maven/net/fabricmc/fabric-api/fabric-api/";
        String jar = api + "0.1.0+1.21.1/fabric-api-0.1.0+1.21.1.jar";
        source.put(api + "maven-metadata.xml",
                "<versions><version>0.1.0+1.21.1</version><version>0.2.0+1.20.4</version></versions>");
        source.put(jar, "abc");
        source.publishSha1(jar, "a9993e364706816aba3e25717850c26c9cd0d89d");

        ServerTemplate.Info info = installer.install(fabricPlan(), true, step -> { });

        assertEquals("abc", Files.readString(info.dir().resolve("jarprobe-deps").resolve("fabric-api.jar")));
    }

    @Test
    void aVersionWithoutASuitableJavaIsNotOffered() throws Exception {
        ModRequirements mod = fabricMod(">=1.20.4 <1.21.2", ">=0.15");

        // Minecraft 1.21.1 needs Java 21; with only Java 17 the older 1.20.4 is taken.
        InstallPlan plan = installer.plan(mod, library, javas("17.0.6")).orElseThrow();
        assertEquals("1.20.4", plan.minecraft().toString());
        assertEquals(17, plan.javaMajor());

        assertEquals(Optional.empty(), installer.plan(mod, library, javas("1.8.0_392")));
    }

    @Test
    void aMinecraftOlderThanTheAgentIsNeverOffered() throws Exception {
        // 1.16.5 runs on Java 8/11 only, and the agent of JarProbe does not load there.
        assertEquals(Optional.empty(),
                installer.plan(fabricMod("1.16.5", ">=0.15"), library, javas("1.8.0_392", "21.0.2")));
    }

    @Test
    void aVersionTheOfficialListsDoNotHaveGivesNoPlan() throws Exception {
        assertEquals(Optional.empty(),
                installer.plan(fabricMod(">=1.19 <1.20", ">=0.15"), library, javas("17.0.6", "21.0.2")));
        assertEquals(Optional.empty(),
                installer.plan(fabricMod(">=1.20.4", ">=99.0"), library, javas("17.0.6", "21.0.2")));
    }

    @Test
    void aVersionWhoseInstallerIsNotPublishedIsSkipped() throws Exception {
        // The Forge maven has the installer of 1.20.4-49.0.38 and no installer of the newer 1.21-51.0.33.
        String published = "/forge/1.20.4-49.0.38/forge-1.20.4-49.0.38-installer.jar";
        source.put(published, installerJar);

        InstallPlan plan = installer.plan(new ModRequirements(LoaderType.FORGE, none(), none(), none(), null, null),
                library, javas("17.0.6", "21.0.2")).orElseThrow();

        assertEquals("1.20.4", plan.minecraft().toString());
        assertEquals("49.0.38", plan.loaderVersion().toString());
        assertEquals(source.uri(published), plan.installer());
    }

    @Test
    void withoutTheAcceptedEulaNothingIsDownloadedAtAll() throws Exception {
        InstallPlan plan = fabricPlan();

        IllegalStateException refused = assertThrows(IllegalStateException.class,
                () -> installer.install(plan, false, step -> { }));

        assertTrue(refused.getMessage().contains("не принята"), refused.getMessage());
        assertTrue(refused.getMessage().contains(EULA.toString()), refused.getMessage());
        assertEquals(List.of(), listing(library));
    }

    @Test
    void theInstalledServerStaysInTheLibraryWithTheEulaAccepted() throws Exception {
        InstallPlan plan = fabricPlan();
        List<String> progress = new ArrayList<>();

        ServerTemplate.Info info = installer.install(plan, true, progress::add);

        assertEquals(plan.target(), info.dir());
        assertEquals(LoaderType.FABRIC, info.loader());
        assertEquals("1.21.1", info.minecraft().toString());
        assertEquals("0.16.9", info.loaderVersion().toString());
        assertTrue(Files.isRegularFile(info.dir().resolve("fabric-server-launch.jar")));
        // eula.txt appears only after the user accepted the licence themselves.
        assertTrue(ServerTemplate.eulaAccepted(info.dir()));
        assertTrue(Files.readString(info.dir().resolve("eula.txt")).contains(EULA.toString()));
        // The console of the installer stays, the installer itself does not: JarProbe keeps nobody's files.
        assertTrue(Files.readString(info.dir().resolve(ServerInstaller.LOG)).contains("Successfully installed"));
        assertTrue(listing(info.dir()).stream().noneMatch(name -> name.contains("jarprobe-loader-installer")),
                listing(info.dir()).toString());
        // Nothing is left aside: the library has the template and nothing else.
        assertEquals(List.of("fabric-1.21.1-0.16.9"), listing(library));
        String said = String.join("\n", progress);
        assertTrue(said.contains("Скачиваю установщик Fabric"), said);
        assertTrue(said.contains("Запускаю официальный установщик"), said);
        assertTrue(said.contains("Установщик: "), said);
    }

    @Test
    void anInstallerThatFailedLeavesNothingInTheLibrary() throws Exception {
        Files.writeString(library.resolve("fail-install.txt"), "", StandardCharsets.UTF_8);
        InstallPlan plan = fabricPlan();

        IOException failed = assertThrows(IOException.class, () -> installer.install(plan, true, step -> { }));

        assertTrue(failed.getMessage().contains("завершился с кодом 1"), failed.getMessage());
        assertFalse(Files.exists(plan.target()), "недоустановленный шаблон остался в библиотеке");
        assertEquals(List.of("fail-install.txt"), listing(library));
    }

    @Test
    void anInstallerThatPreparedNoServerIsNotATemplate() throws Exception {
        Files.writeString(library.resolve("empty-install.txt"), "", StandardCharsets.UTF_8);
        InstallPlan plan = fabricPlan();

        IOException failed = assertThrows(IOException.class, () -> installer.install(plan, true, step -> { }));

        assertTrue(failed.getMessage().contains("подготовленного сервера"), failed.getMessage());
        assertEquals(List.of("empty-install.txt"), listing(library));
    }

    @Test
    void anInstallerWithAWrongSha1IsNotRun() throws Exception {
        source.publishSha1(FABRIC_INSTALLER, "0000000000000000000000000000000000000000");
        InstallPlan plan = fabricPlan();

        IOException failed = assertThrows(IOException.class, () -> installer.install(plan, true, step -> { }));

        assertTrue(failed.getMessage().contains("не совпал с опубликованным sha1"), failed.getMessage());
        assertEquals(List.of(), listing(library));
    }

    @Test
    void anExistingFolderIsNotOverwritten() throws Exception {
        InstallPlan plan = fabricPlan();
        Files.createDirectories(plan.target());
        Files.writeString(plan.target().resolve("mine.txt"), "my server", StandardCharsets.UTF_8);

        IOException refused = assertThrows(IOException.class, () -> installer.install(plan, true, step -> { }));

        assertTrue(refused.getMessage().contains("уже есть"), refused.getMessage());
        assertEquals("my server", Files.readString(plan.target().resolve("mine.txt")));
    }

    /** The plan of the install test: built by hand, so the install itself is what is being checked. */
    private InstallPlan fabricPlan() {
        return new InstallPlan(LoaderType.FABRIC, Version.of("1.21.1"), Version.of("0.16.9"),
                source.uri(FABRIC_INSTALLER), installerJar.length, library,
                Path.of(System.getProperty("java.home")), Runtime.version().feature(), EULA);
    }

    private static ModRequirements fabricMod(String minecraft, String loaderVersion) {
        return new ModRequirements(LoaderType.FABRIC, requirement(minecraft), requirement(loaderVersion),
                none(), null, null);
    }

    private static ModRequirements.Requirement requirement(String spec) {
        return new ModRequirements.Requirement(spec, VersionRange.fabric(List.of(spec)).orElse(null));
    }

    private static ModRequirements.Requirement none() {
        return new ModRequirements.Requirement(null, null);
    }

    /** Fake Java installations: a release file and an empty bin/java, nothing is started from them. */
    private JavaRuntimes javas(String... versions) throws IOException {
        List<Path> homes = new ArrayList<>();
        for (String version : versions) {
            Path home = tempDir.resolve("jdk-" + version);
            Files.createDirectories(home.resolve("bin"));
            Files.writeString(home.resolve("release"), "JAVA_VERSION=\"" + version + "\"" + System.lineSeparator());
            Files.writeString(JavaRuntimes.executable(home), "");
            homes.add(home);
        }
        return new JavaRuntimes(homes, null);
    }

    private static List<String> listing(Path dir) throws IOException {
        try (Stream<Path> children = Files.list(dir)) {
            return children.map(child -> child.getFileName().toString()).sorted().toList();
        }
    }
}
