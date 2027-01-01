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
        assertThrows(IOException.class, () -> new ClientInstaller().prepare(temp.resolve("none.jar"),cache,false,s -> {}));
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
        assertEquals(template,new ClientInstaller().prepare(input,temp,true,s -> fail("Should be offline")));
        var server = mod("server","1.20.1");
        assertTrue(ServerMod.read(server,true).isEmpty());
        assertTrue(ClientInstaller.cached(temp,ModRequirements.read(server).orElseThrow()).isEmpty());
        assertThrows(IOException.class, () -> new ClientInstaller().prepare(server,temp,true,s -> {}));
    }

    @Test void linuxLibrariesAndMinimalAssets() throws IOException {
        var json = new ObjectMapper();
        assertTrue(ClientInstaller.linux(json.readTree("{}")));
        assertFalse(ClientInstaller.linux(json.readTree("""
                {"rules":[{"action":"allow","os":{"name":"windows"}}]}""")));
        assertTrue(ClientInstaller.linux(json.readTree("""
                {"rules":[{"action":"allow","os":{"name":"linux"}}]}""")));
        assertFalse(ClientInstaller.needed("minecraft/sounds/music/game.ogg"));
        assertFalse(ClientInstaller.needed("minecraft/lang/fr_fr.json"));
        assertTrue(ClientInstaller.needed("minecraft/font/unifont.zip"));
        assertTrue(ClientInstaller.needed("minecraft/lang/ru_ru.json"));
    }

    @Test void clientMustStayIsolated() {
        var options = new Scan.Options(Scan.DEFAULT_SERVER_TIMEOUT,false,null).withClient(temp);
        assertTrue(options.sandbox());
        assertFalse(options.viaServer());
        assertThrows(IllegalArgumentException.class, () -> options.withSandbox(false));
        assertEquals(temp,options.withModrinth(true).clientTemplate());
    }
}
