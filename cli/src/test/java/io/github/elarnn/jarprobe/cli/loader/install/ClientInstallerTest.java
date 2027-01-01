package io.github.elarnn.jarprobe.cli.loader.install;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.elarnn.jarprobe.cli.Scan;
import io.github.elarnn.jarprobe.cli.loader.ModRequirements;
import io.github.elarnn.jarprobe.cli.loader.ServerMod;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.*;
import java.nio.file.*;
import java.util.List;
import java.util.jar.*;
import static org.junit.jupiter.api.Assertions.*;

class ClientInstallerTest {
    @TempDir Path temp;

    private Path mod(String side, String mc) throws IOException {
        var path = temp.resolve("mod-mc"+mc+".jar");
        try (var jar = new JarOutputStream(Files.newOutputStream(path))) {
            jar.putNextEntry(new JarEntry("fabric.mod.json"));
            jar.write(("""
                {"schemaVersion":1,"id":"example","version":"1","environment":"%s",
                 "depends":{"minecraft":"%s","fabricloader":">=0.15.10"}}
                """).formatted(side,mc).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        return path;
    }

    @Test void noSetupWithoutConsent() {
        var cache = temp.resolve("cache");
        assertThrows(IOException.class, () -> new ClientInstaller(false).prepare(temp.resolve("none.jar"),cache,false,s -> {}));
        assertFalse(Files.exists(cache));
    }

    @Test void matchingClientOnlyAndServerOnly() throws Exception {
        Path input = mod("client","1.21.1");
        var mod = ModRequirements.read(input).orElseThrow();
        Path template = Files.createDirectory(temp.resolve("fabric-1.21.1-0.16.14"));
        Files.write(template.resolve("client.info"),List.of("1.21.1","0.16.14","17"));
        assertTrue(ClientInstaller.cached(temp,mod).isEmpty());
        Files.createFile(template.resolve("client.jar"));
        Files.createFile(template.resolve("classpath.txt"));
        assertEquals(template,new ClientInstaller(false).prepare(input,temp,true,s -> fail("Should be offline")));
        var server = mod("server","1.20.1");
        assertTrue(ServerMod.read(server,true).isEmpty());
        assertTrue(ClientInstaller.cached(temp,ModRequirements.read(server).orElseThrow()).isEmpty());
        assertThrows(IOException.class, () -> new ClientInstaller(false).prepare(server,temp,true,s -> {}));
    }

    private static boolean fits(String name, String os, boolean windows) throws IOException {
        return ClientInstaller.fits(new ObjectMapper().readTree("""
                {"name":"%s","rules":[{"action":"allow","os":{"name":"%s"}}]}""".formatted(name, os)), windows);
    }

    @Test void librariesOfTheRightSystemAndProcessor() throws IOException {
        var anywhere = new ObjectMapper().readTree("{}");
        assertTrue(ClientInstaller.fits(anywhere, false) && ClientInstaller.fits(anywhere, true));
        String glfw = "org.lwjgl:lwjgl-glfw:3.3.3:natives-";
        assertTrue(fits(glfw + "linux", "linux", false));
        assertFalse(fits(glfw + "linux", "linux", true));
        assertTrue(fits(glfw + "windows", "windows", true));
        assertFalse(fits(glfw + "windows", "windows", false));
        // Mojang's rules name only the system, so the other processors have to be told by the name.
        assertFalse(fits(glfw + "windows-x86", "windows", true));
        assertFalse(fits(glfw + "windows-arm64", "windows", true));
        assertTrue(fits("io.netty:netty-transport-native-epoll:4.1.97.Final:linux-x86_64", "linux", false));
        assertFalse(fits("io.netty:netty-transport-native-epoll:4.1.97.Final:linux-aarch_64", "linux", false));
    }

    @Test void onlyTheNeededAssets() {
        assertFalse(ClientInstaller.needed("minecraft/sounds/music/game.ogg"));
        assertFalse(ClientInstaller.needed("minecraft/lang/fr_fr.json"));
        assertTrue(ClientInstaller.needed("minecraft/font/unifont.zip"));
        assertTrue(ClientInstaller.needed("minecraft/lang/ru_ru.json"));
    }

    @Test void clientRunsWhereTheOptionsSay() {
        var options = new Scan.Options(Scan.DEFAULT_SERVER_TIMEOUT,false,temp);
        var sandbox = options.withSandbox(true).withClient(temp);
        assertTrue(sandbox.sandbox());
        assertFalse(sandbox.viaServer());
        var local = options.withClient(temp);
        assertFalse(local.sandbox());
        assertEquals(temp, local.workRoot());
        assertThrows(IllegalArgumentException.class, () -> new Scan.Options(Scan.DEFAULT_SERVER_TIMEOUT,true,null,
                false,null,null,false,false,false,temp));
    }

    /** A client that cannot start must not run the mod some other way or leave its files behind. */
    @Test void aBrokenLocalClientIsReportedAndLeavesNothing() throws Exception {
        Path client = Files.createDirectory(temp.resolve("client"));
        Files.write(client.resolve("client.info"),List.of("1.21.1","0.16.14","17"));
        Files.write(client.resolve("classpath.txt"),List.of("client.jar"));
        Files.createFile(client.resolve("client.jar"));
        Path runs = Files.createDirectory(temp.resolve("runs"));
        var report = Scan.run(mod("client","1.21.1"), new Scan.Options(Scan.DEFAULT_TIMEOUT,false,runs).withClient(client));
        assertFalse(report.run().executed());
        assertFalse(report.run().sandbox());
        assertNotNull(report.unverified());
        try (var left = Files.list(runs)) {
            assertEquals(0, left.count());
        }
    }
}
