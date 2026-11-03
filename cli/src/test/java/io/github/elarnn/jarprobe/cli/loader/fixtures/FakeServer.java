package io.github.elarnn.jarprobe.cli.loader.fixtures;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.jar.Attributes;
import java.util.jar.JarFile;
import java.util.jar.Manifest;

/**
 * A replacement for the real fabric-server-launch.jar / Forge run script for the LoaderEnvironment test:
 * instead of really loading Minecraft it just runs main() of the single jar from mods/ -
 * exactly the behavior (a suspicious connection to localhost) the agent should see.
 * It does not try to emulate the real entrypoints/@Mod semantics: that is not LoaderEnvironment's job
 * but the job of the real loader and the static rules FabricModRule/ForgeEntryPointRule.
 * After that it waits for a "stop" command on stdin, like a real Minecraft server.
 */
public final class FakeServer {

    private FakeServer() {
    }

    public static void main(String[] args) throws Exception {
        Path modsDir = Path.of("mods");
        List<Path> mods;
        try (var files = Files.list(modsDir)) {
            mods = files.filter(p -> p.toString().endsWith(".jar")).toList();
        }
        if (mods.isEmpty()) {
            throw new IllegalStateException("в mods/ нет jar — installMod не сработал");
        }
        runMod(mods.get(0));

        // The same ready line a real Minecraft server prints once the world is loaded, under every loader.
        System.out.println("[Server thread/INFO]: Done (0.01s)! For help, type \"help\"");
        BufferedReader stdin = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        String line;
        while ((line = stdin.readLine()) != null) {
            if (line.strip().equals("stop")) {
                break;
            }
        }
        System.out.println("fake-server: stopped");
    }

    private static void runMod(Path modJar) throws Exception {
        String mainClassName;
        try (JarFile jar = new JarFile(modJar.toFile())) {
            Manifest manifest = jar.getManifest();
            mainClassName = manifest.getMainAttributes().getValue(Attributes.Name.MAIN_CLASS);
        }
        try (URLClassLoader loader = new URLClassLoader(new URL[]{modJar.toUri().toURL()},
                FakeServer.class.getClassLoader())) {
            Class<?> mainClass = Class.forName(mainClassName, true, loader);
            mainClass.getMethod("main", String[].class).invoke(null, (Object) new String[0]);
        }
    }
}
