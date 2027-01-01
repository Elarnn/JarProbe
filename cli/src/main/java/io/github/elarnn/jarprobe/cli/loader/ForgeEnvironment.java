/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli.loader;

import io.github.elarnn.jarprobe.core.Lang;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Locale;
import java.util.Map;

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
        this(serverTemplate, copyRoot, null);
    }

    /**
     * @param javaHome the Java to run the server on (stage 17b); null - whatever "java" the run script finds.
     *                 The script calls plain "java", so this Java goes first on PATH and into JAVA_HOME
     */
    public ForgeEnvironment(Path serverTemplate, Path copyRoot, Path javaHome) {
        super(serverTemplate, copyRoot, javaHome);
    }

    @Override
    void checkTemplate() throws IOException {
        if (!Files.isRegularFile(runScript())) {
            throw new IOException(Lang.t("The server template has no " + runScript().getFileName()
                            + " - only modern Forge/NeoForge (1.17+) started through the run script are supported;"
                            + " Forge 1.12.2 is not supported",
                    "В шаблоне сервера нет " + runScript().getFileName()
                            + " — поддерживаются только современные Forge/NeoForge (1.17+) с запуском через run-скрипт;"
                            + " Forge 1.12.2 не поддерживается"));
        }
        if (!Files.isRegularFile(workDir.resolve(USER_JVM_ARGS))) {
            throw new IOException(Lang.t("The server template has no " + USER_JVM_ARGS
                            + " - only modern Forge/NeoForge (1.17+) are supported; Forge 1.12.2 is not supported",
                    "В шаблоне сервера нет " + USER_JVM_ARGS
                            + " — поддерживаются только современные Forge/NeoForge (1.17+); Forge 1.12.2 не поддерживается"));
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
        dropPause(runScript());
        String script = runScript().toAbsolutePath().toString();
        ProcessBuilder builder = isWindows()
                ? new ProcessBuilder("cmd.exe", "/c", script, "nogui")
                : new ProcessBuilder("sh", script, "nogui");
        if (javaHome != null) {
            // Windows calls the variable Path: the existing name is kept so there is no second entry.
            Map<String, String> env = builder.environment();
            String name = env.keySet().stream().filter(key -> key.equalsIgnoreCase("PATH")).findFirst().orElse("PATH");
            String path = env.get(name);
            String bin = javaHome.resolve("bin").toAbsolutePath().toString();
            env.put(name, path == null || path.isEmpty() ? bin : bin + File.pathSeparator + path);
            env.put("JAVA_HOME", javaHome.toAbsolutePath().toString());
        }
        process = builder.directory(workDir.toFile())
                .redirectErrorStream(true)
                .redirectOutput(workDir.resolve("output.log").toFile())
                .start();
    }

    /** The official run.bat ends with "pause": nobody presses the key here, and the script outlives a dead server. */
    private static void dropPause(Path script) throws IOException {
        String text = Files.readString(script, StandardCharsets.ISO_8859_1);
        String without = text.replaceAll("(?im)^[ \\t@]*pause\\b.*$", "");
        if (!without.equals(text)) {
            Files.writeString(script, without, StandardCharsets.ISO_8859_1);
        }
    }

    private Path runScript() {
        return workDir.resolve(isWindows() ? "run.bat" : "run.sh");
    }

    private static boolean isWindows() {
        return System.getProperty("os.name").toLowerCase(Locale.ROOT).startsWith("windows");
    }
}
