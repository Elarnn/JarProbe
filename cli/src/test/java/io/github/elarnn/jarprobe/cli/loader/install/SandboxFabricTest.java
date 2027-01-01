package io.github.elarnn.jarprobe.cli.loader.install;

import io.github.elarnn.jarprobe.cli.loader.ServerTemplate;
import io.github.elarnn.jarprobe.cli.loader.TemplateLibrary;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.*;
import java.util.jar.*;
import static org.junit.jupiter.api.Assertions.*;

class SandboxFabricTest {
    @TempDir Path temp;

    private Path mod(String side) throws IOException {
        var path = temp.resolve(side + ".jar");
        try (var jar = new JarOutputStream(Files.newOutputStream(path))) {
            jar.putNextEntry(new JarEntry("fabric.mod.json"));
            jar.write(("""
                {"schemaVersion":1,"id":"example","version":"1","environment":"%s",
                 "depends":{"minecraft":"1.21.1","fabricloader":">=0.15.10"}}
                """).formatted(side).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        return path;
    }

    @Test void noNetworkForClientOrReadyCache() throws Exception {
        Path library = temp.resolve("servers");
        var fabric = new SandboxFabric();
        assertTrue(fabric.plan(mod("client"), library).isEmpty());
        Path dir = Files.createDirectories(library.resolve("fabric-1.21.1-0.16.14"));
        try (var jar = new JarOutputStream(Files.newOutputStream(dir.resolve("fabric-server-launch.jar")))) {
            jar.finish();
        }
        Files.writeString(dir.resolve("eula.txt"), "eula=true");
        assertTrue(fabric.plan(mod("server"), library).isEmpty());
    }

    @Test void consentChecksumAndReuse() throws Exception {
        final String sha = "a9993e364706816aba3e25717850c26c9cd0d89d";
        Path library = temp.resolve("servers");
        Path input = mod("server");
        try (var source = new FakeSource()) {
            source.fillLists();
            var fabric = new SandboxFabric(source.sources(), source.uri("/"));
            var plan = fabric.plan(input, library).orElseThrow();
            assertTrue(plan.title().contains("1.21.1"));
            assertThrows(IllegalStateException.class, () -> fabric.install(plan, false, s -> {}));
            assertFalse(Files.exists(library));
            source.put("/mojang/version_manifest_v2.json", """
                {"versions":[{"id":"1.21.1","type":"release","url":"%s"}]}
                """.formatted(source.uri("/mc")));
            source.put("/mc", """
                {"downloads":{"server":{"url":"%s","size":3,"sha1":"%s"}}}
                """.formatted(source.uri("/server"),sha));
            source.put("/server","bad");
            assertThrows(IOException.class, () -> fabric.install(plan,true,s -> {}));
            assertTrue(TemplateLibrary.list(library).isEmpty());
            source.put("/server","abc");
            source.put(plan.installer().getPath(), """
                {"libraries":[{"name":"net.fabricmc:intermediary:1.21.1"},{"name":"net.fabricmc:fabric-loader:0.16.14"}]}
                """);
            for (String coord : new String[]{"net.fabricmc:intermediary:1.21.1","net.fabricmc:fabric-loader:0.16.14"}) {
                String path = "/" + SandboxFabric.libraryPath(coord);
                source.put(path,"abc");
                source.publishSha1(path,sha);
            }
            source.put("/net/fabricmc/fabric-api/fabric-api/maven-metadata.xml","<metadata/>");
            fabric.install(plan,true,s -> {});
            assertTrue(ServerTemplate.eulaAccepted(plan.target()));
            assertTrue(Files.isRegularFile(plan.target().resolve("jarprobe-classpath.txt")));
            assertTrue(fabric.plan(input,library).isEmpty());
        }
    }

    @Test void rejectBadCoordinates() {
        for (String value : new String[]{"net.fabricmc:../bad:0","a:b:..","a:b:c:d","/abs:a:b"})
            assertThrows(IOException.class, () -> SandboxFabric.libraryPath(value));
    }
}
