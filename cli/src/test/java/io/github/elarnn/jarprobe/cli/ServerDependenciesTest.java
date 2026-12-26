/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli;

import io.github.elarnn.jarprobe.cli.loader.*;
import io.github.elarnn.jarprobe.cli.loader.fixtures.FakeServer;
import io.github.elarnn.jarprobe.cli.loader.fixtures.TestJars;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.List;
import java.util.zip.*;

import static org.junit.jupiter.api.Assertions.*;

class ServerDependenciesTest {
    @TempDir Path temp;

    private ServerTemplate.Info template(String name, String version) throws IOException {
        Path dir = Files.createDirectories(temp.resolve(name));
        Files.writeString(dir.resolve("eula.txt"), "eula=true\n");
        return new ServerTemplate.Info(dir, LoaderType.FABRIC, Version.of(version), Version.of("0.16.0"));
    }

    private Path jar(Path path, String name, String text) throws IOException {
        Files.createDirectories(path.getParent());
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(path))) {
            zip.putNextEntry(new ZipEntry(name));
            zip.write(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        return path;
    }

    private Path fabric(Path dir, String id, String version, String extra) throws IOException {
        return jar(dir.resolve(id + ".jar"), "fabric.mod.json",
                "{\"schemaVersion\":1,\"id\":\"" + id + "\",\"version\":\"" + version + "\"" + extra + "}");
    }

    @Test void readyServerHasOnlyRequiredModsAndTemplateIsIntact() throws Exception {
        Path server = template("server", "1.21.1").dir();
        TestJars.writeRunnableJar(server.resolve("fabric-server-launch.jar"), FakeServer.class);
        Files.writeString(server.resolve("addon.marker"), "");
        Path pool = server.resolve("jarprobe-deps");
        fabric(pool, "base", "2.0", ",\"depends\":{\"helper\":\"*\"}");
        fabric(pool, "helper", "1.0", ",\"depends\":{\"base\":\"*\"}");
        fabric(pool, "unrelated", "1", "");
        Path old = fabric(server.resolve("mods"), "jarprobe-fabric-sample", "0.9", "");
        Path sample = Path.of(System.getProperty("jarprobe.samplesDir"), "fabric-mod-sample.jar");
        Path target = Files.copy(sample, temp.resolve("addon.jar"));
        try (var fs = FileSystems.newFileSystem(target)) {
            Path json = fs.getPath("/fabric.mod.json");
            Files.writeString(json, Files.readString(json).replace("\"fabricloader\"", "\"base\":\">=2\", \"fabricloader\""));
        }
        var report = Scan.run(target, new Scan.Options(Duration.ofSeconds(40), false, temp, false, true, server));
        assertTrue(report.run().server().ready(), report.run().server().text());
        assertNull(report.unverified());
        assertTrue(report.run().server().choice().contains("helper.jar"));
        assertTrue(Files.exists(old));
        assertFalse(Files.exists(server.resolve("mods/base.jar")));
    }

    @Test void blockedDependencyPreventsAnyFallbackExecution() throws Exception {
        Path server = template("server", "1.21.1").dir();
        TestJars.writeRunnableJar(server.resolve("fabric-server-launch.jar"), FakeServer.class);
        Path dep = fabric(server.resolve("jarprobe-deps"), "base", "1", "");
        Path target = fabric(temp, "addon", "1", ",\"depends\":{\"base\":\"*\"}");
        Path db = Files.writeString(temp.resolve("signatures.tsv"), Scan.digest(dep, "SHA-256") + "\tTestFamily\tFixture");
        String old = System.setProperty("jarprobe.signatures", db.toString());
        try {
            var report = Scan.run(target, new Scan.Options(Duration.ofSeconds(5), false, temp, false, true, server));
            assertFalse(report.run().executed());
            assertNull(report.run().server());
            assertTrue(report.run().skippedReason().contains("base.jar"));
            assertNull(report.identification().exactFamily());
            assertTrue(Files.exists(dep));
        } finally {
            if (old == null) System.clearProperty("jarprobe.signatures");
            else System.setProperty("jarprobe.signatures", old);
        }
    }

    @Test void clientOnlySkipsServerAndStandaloneFallback() throws Exception {
        Path target = fabric(temp, "clientmod", "1", ",\"environment\":\"client\"");
        var report = Scan.run(target, new Scan.Options(Duration.ofSeconds(5), false, temp, false, true, null));
        assertFalse(report.run().executed());
        assertNull(report.run().server());
        assertTrue(report.unverified().reason().contains("environment=client"));
    }

    @Test void prefersCompatibleTemplateAndIgnoresSiblingsAndWrongVersions() throws Exception {
        var older = template("older","1.21.1");
        var newer = template("newer","1.21.2");
        var target = ServerMod.read(fabric(temp,"addon","1",",\"depends\":{\"base\":\">=2\"}")).orElseThrow();
        fabric(temp,"base","2","");
        fabric(newer.dir().resolve("jarprobe-deps"),"base","1","");
        assertEquals(List.of("base >=2"), ServerDependencies.resolve(newer,target).unresolved());
        fabric(older.dir().resolve("jarprobe-deps"),"base","2",",\"depends\":{\"minecraft\":\">=1.21- <1.21.2-\"}");
        assertEquals(older, ServerRunner.chooseTemplate(temp,List.of(newer,older),target).template());
        assertFalse(VersionRange.fabric(List.of(">=1.21- <1.21.2-")).orElseThrow().matches(newer.minecraft()));
    }

    @Test void conflictingJavaDependencyIsSkippedAndCompatibleOneRaisesJavaMinimum() throws Exception {
        var server = template("server", "1.21.1");
        Path pool = server.dir().resolve("jarprobe-deps");
        var target = ServerMod.read(fabric(temp,"addon","1",",\"depends\":{\"base\":\"*\",\"java\":\"<25\"}")).orElseThrow();
        Path first = fabric(pool,"base","3",",\"depends\":{\"java\":\">=25\"}");
        Files.move(first, pool.resolve("newest.jar"));
        Path second = fabric(pool,"base","2",",\"depends\":{\"java\":\">=22\"}");
        var result = ServerDependencies.resolve(server,target);
        assertEquals(List.of(second),result.additions());
        assertFalse(result.javaRequirement().allows(Version.of("21")));
        assertTrue(result.javaRequirement().allows(Version.of("22")));
    }

    @Test void bundledApiModuleSatisfiesDependency() throws Exception {
        var server = template("server","1.21.1");
        Path api = fabric(server.dir().resolve("jarprobe-deps"),"api","1",",\"jars\":[{\"file\":\"module.jar\"}]");
        try (var fs = FileSystems.newFileSystem(api)) {
            Files.copy(fabric(temp,"module","1.2",""), fs.getPath("/module.jar"));
        }
        var target = ServerMod.read(fabric(temp,"addon","1",",\"depends\":{\"module\":\">=1\"}")).orElseThrow();
        var result = ServerDependencies.resolve(server,target);
        assertEquals(List.of(api),result.additions());
        assertTrue(result.unresolved().isEmpty());
    }

    @Test void forgeAndNeoForgeFilterOptionalAndClientDependencies() throws Exception {
        for (var loader : List.of(LoaderType.FORGE, LoaderType.NEOFORGE)) {
            var server = new ServerTemplate.Info(temp.resolve(loader.name()),loader,null,null);
            String entry = loader == LoaderType.FORGE ? "META-INF/mods.toml" : "META-INF/neoforge.mods.toml";
            Path base = jar(server.dir().resolve("jarprobe-deps/base.jar"), entry, "[[mods]]\nmodId=\"base\"\nversion=\"2.0\"");
            Path target = jar(temp.resolve("addon.jar"), entry, """
                    [[mods]]
                    modId="addon"
                    [[dependencies.addon]]
                    modId="base"
                    versionRange="[2,3)"
                    [[dependencies.addon]]
                    modId="optional"
                    mandatory=false
                    [[dependencies.addon]]
                    modId="clientlib"
                    side="CLIENT"
                    [[dependencies.addon]]
                    modId="other"
                    type="optional"
                    """);
            var result = ServerDependencies.resolve(server, ServerMod.read(target).orElseThrow());
            assertEquals(List.of(base),result.additions());
            assertTrue(result.unresolved().isEmpty());
        }
    }
}
