package io.github.elarnn.jarprobe.cli.loader;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Locale;

/**
 * Launch via the run script of modern Forge/NeoForge (1.17+): their installer in server mode
 * generates run.bat/run.sh and user_jvm_args.txt - a file meant specifically for
 * custom JVM arguments (the loader itself does not touch it on updates). The agent
 * is added there.
 *
 * Forge 1.12.2 (Java 8, old launch without a run script and user_jvm_args.txt) is not supported.
 */
public final class ForgeEnvironment extends AbstractServerEnvironment {

    static final String USER_JVM_ARGS = "user_jvm_args.txt";
    private static final String MARKER = "# jarprobe-agent";

    public ForgeEnvironment(Path serverTemplate) {
        this(serverTemplate, null);
    }

    /** @param copyRoot where to create the working copy of the template; null - the system temp folder */
    public ForgeEnvironment(Path serverTemplate, Path copyRoot) {
        super(serverTemplate, copyRoot);
    }

    @Override
    void checkTemplate() throws IOException {
        if (!Files.isRegularFile(runScript())) {
            throw new IOException("В шаблоне сервера нет " + runScript().getFileName()
                    + " — поддерживаются только современные Forge/NeoForge (1.17+) с запуском через run-скрипт;"
                    + " Forge 1.12.2 не поддерживается");
        }
        if (!Files.isRegularFile(workDir.resolve(USER_JVM_ARGS))) {
            throw new IOException("В шаблоне сервера нет " + USER_JVM_ARGS
                    + " — поддерживаются только современные Forge/NeoForge (1.17+); Forge 1.12.2 не поддерживается");
        }
    }

    @Override
    public void configureAgent(Path agentJar, Path eventsFile, String extraArgs) throws IOException {
        super.configureAgent(agentJar, eventsFile, extraArgs);
        Path userJvmArgs = workDir.resolve(USER_JVM_ARGS);
        String existing = Files.readString(userJvmArgs, StandardCharsets.UTF_8);
        if (!existing.contains(MARKER)) {
            // java reads user_jvm_args.txt as an @-file (JEP 292): inside quotes (any kind) \ is an escape character,
            // and \c for a non-special c is swallowed entirely - the backslashes of a Windows path disappear.
            // Windows accepts / as a path separator exactly like \, so we avoid escaping
            // by converting the path to /; we keep the quotes - they are still needed in case of spaces in the path.
            String argForFile = agentArg.replace('\\', '/');
            String addition = System.lineSeparator() + MARKER + System.lineSeparator()
                    + "'" + argForFile + "'" + System.lineSeparator();
            Files.writeString(userJvmArgs, addition, StandardCharsets.UTF_8, StandardOpenOption.APPEND);
        }
    }

    @Override
    public void start() throws IOException {
        String script = runScript().toAbsolutePath().toString();
        ProcessBuilder builder = isWindows()
                ? new ProcessBuilder("cmd.exe", "/c", script)
                : new ProcessBuilder("sh", script);
        process = builder.directory(workDir.toFile())
                .redirectErrorStream(true)
                .redirectOutput(workDir.resolve("output.log").toFile())
                .start();
    }

    private Path runScript() {
        return workDir.resolve(isWindows() ? "run.bat" : "run.sh");
    }

    private static boolean isWindows() {
        return System.getProperty("os.name").toLowerCase(Locale.ROOT).startsWith("windows");
    }
}
