package io.github.elarnn.jarprobe.cli.loader;

import io.github.elarnn.jarprobe.cli.JavaExecutable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Launch via fabric-server-launch.jar - a file with this name is created by the official
 * fabric-installer.jar when installing in server mode.
 */
public final class FabricEnvironment extends AbstractServerEnvironment {

    static final String LAUNCHER_JAR = "fabric-server-launch.jar";

    public FabricEnvironment(Path serverTemplate) {
        this(serverTemplate, null);
    }

    /** @param copyRoot where to create the working copy of the template; null - the system temp folder */
    public FabricEnvironment(Path serverTemplate, Path copyRoot) {
        super(serverTemplate, copyRoot);
    }

    @Override
    void checkTemplate() throws IOException {
        if (!Files.isRegularFile(workDir.resolve(LAUNCHER_JAR))) {
            throw new IOException("В шаблоне сервера нет " + LAUNCHER_JAR
                    + " — это не подготовленный Fabric-сервер (нужен java -jar fabric-installer.jar server)");
        }
    }

    @Override
    public void start() throws IOException {
        process = new ProcessBuilder(JavaExecutable.path(), agentArg, "-jar", LAUNCHER_JAR, "nogui")
                .directory(workDir.toFile())
                .redirectErrorStream(true)
                .redirectOutput(workDir.resolve("output.log").toFile())
                .start();
    }
}
