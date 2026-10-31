package io.github.elarnn.jarprobe.cli;

import java.nio.file.Path;
import java.util.Locale;

/** Path to the java of the same JVM the scanner runs in: the agent is built for exactly that one. */
public final class JavaExecutable {

    private JavaExecutable() {
    }

    public static String path() {
        boolean windows = System.getProperty("os.name").toLowerCase(Locale.ROOT).startsWith("windows");
        return Path.of(System.getProperty("java.home"), "bin", windows ? "java.exe" : "java").toString();
    }
}
