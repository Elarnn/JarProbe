package io.github.elarnn.jarprobe.cli.loader;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Optional;

/**
 * A server folder prepared by the user with the official installer (stage 17): which loader it runs and whether
 * the Minecraft EULA is accepted in it. The folder is only read here - it is never run or changed, a copy of it is.
 */
public final class ServerTemplate {

    static final String EULA = "eula.txt";

    private ServerTemplate() {
    }

    /**
     * Loader of the server in the folder. Fabric is recognized by fabric-server-launch.jar, Forge and NeoForge by
     * their libraries: the installer puts them into libraries/net/minecraftforge or libraries/net/neoforged, and the
     * run script refers to them by the same path.
     */
    public static Optional<LoaderType> detect(Path dir) throws IOException {
        if (Files.isRegularFile(dir.resolve(FabricEnvironment.LAUNCHER_JAR))) {
            return Optional.of(LoaderType.FABRIC);
        }
        String scripts = (read(dir.resolve("run.bat")) + "\n" + read(dir.resolve("run.sh")))
                .replace('\\', '/').toLowerCase(Locale.ROOT);
        if (Files.isDirectory(dir.resolve("libraries/net/neoforged")) || scripts.contains("net/neoforged")) {
            return Optional.of(LoaderType.NEOFORGE);
        }
        if (Files.isDirectory(dir.resolve("libraries/net/minecraftforge")) || scripts.contains("net/minecraftforge")) {
            return Optional.of(LoaderType.FORGE);
        }
        return Optional.empty();
    }

    /** The user accepted the EULA in the template (eula=true): JarProbe never accepts it on their behalf. */
    public static boolean eulaAccepted(Path dir) throws IOException {
        for (String line : read(dir.resolve(EULA)).split("\\R")) {
            String setting = line.strip().replace(" ", "").toLowerCase(Locale.ROOT);
            if (setting.equals("eula=true")) {
                return true;
            }
        }
        return false;
    }

    private static String read(Path file) throws IOException {
        return Files.isRegularFile(file) ? Files.readString(file, StandardCharsets.ISO_8859_1) : "";
    }
}
