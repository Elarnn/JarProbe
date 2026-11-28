/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli.loader;

import io.github.elarnn.jarprobe.core.Lang;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * The Javas installed on this machine and which of them a server needs (stage 17b): Minecraft 1.20.5 and newer
 * runs on Java 21, 1.18-1.20.4 on Java 17, older versions on Java 8/11. The agent of JarProbe is built for Java 17,
 * so the servers that need Java 8/11 are not run at all.
 *
 * Only the release file of each installation is read; nothing is started to ask a JVM its version.
 */
public final class JavaRuntimes {

    /** The oldest Java the agent loads in: agent.jar is compiled with --release 17. */
    public static final int AGENT_MIN_JAVA = 17;

    private static final Pattern JAVA_VERSION = Pattern.compile("^JAVA_VERSION=\"?([^\"\\s]+)\"?", Pattern.MULTILINE);
    private static final List<String> VENDOR_FOLDERS = List.of("Java", "Eclipse Adoptium", "Eclipse Foundation",
            "Microsoft", "Zulu", "BellSoft", "Amazon Corretto", "Semeru", "OpenJDK");

    /** One installation: its folder (JAVA_HOME) and the major version. */
    public record Install(Path home, int major) {

        public Path executable() {
            return JavaRuntimes.executable(home);
        }
    }

    /**
     * What Java the server needs.
     *
     * @param min       the oldest suitable major version
     * @param max       the newest suitable one; Integer.MAX_VALUE - no upper limit
     * @param preferred the version the server was made for: taken first when installed
     * @param label     for the report: «Java 17»
     */
    public record Need(int min, int max, int preferred, String label) {

        public boolean accepts(int major) {
            return major >= min && major <= max;
        }
    }

    private final List<Install> installs;
    private final Path current;

    /**
     * @param homes   candidate Java folders; those without a readable release file and bin/java are skipped
     * @param current the folder of the Java JarProbe runs on: among equal versions it is preferred
     */
    public JavaRuntimes(List<Path> homes, Path current) {
        Map<Path, Install> found = new LinkedHashMap<>();
        for (Path home : homes) {
            Path key = canonical(home);
            if (!found.containsKey(key)) {
                readMajor(home).ifPresent(major -> found.put(key, new Install(home, major)));
            }
        }
        this.installs = List.copyOf(found.values());
        this.current = current == null ? null : canonical(current);
    }

    /** The majors JarProbe can download itself (Eclipse Temurin LTS); the agent loads in 17 and newer only. */
    public static final List<Integer> DOWNLOADABLE = List.of(17, 21, 25);

    /** Where the Javas that JarProbe downloaded live: one folder per major version. */
    public static Path managedDir() {
        return Path.of(System.getProperty("user.home"), ".jarprobe", "java");
    }

    /**
     * The majors worth downloading for this need, the one the server was made for first.
     *
     * @param allowed the mod's java requirement; null - none
     */
    public static List<Integer> downloadable(Need need, VersionRange allowed) {
        return DOWNLOADABLE.stream()
                .filter(need::accepts)
                .filter(major -> allowed == null || allowed.matches(Version.of(String.valueOf(major))))
                .sorted(Comparator.comparing((Integer major) -> major != need.preferred()).thenComparingInt(m -> m))
                .toList();
    }

    /** The Javas of this machine: the current one, JAVA_HOME and the usual installation folders. */
    public static JavaRuntimes discover() {
        return discover(managedDir());
    }

    /** @param managed the folder of the Javas JarProbe downloaded; tests pass their own, never the real one */
    public static JavaRuntimes discover(Path managed) {
        Path current = Path.of(System.getProperty("java.home"));
        List<Path> homes = new ArrayList<>();
        homes.add(current);
        System.getenv().forEach((name, value) -> {
            // JAVA_HOME, JAVA_17_HOME, JAVA_HOME_17_X64 (as CI images name them).
            String upper = name.toUpperCase(Locale.ROOT);
            if (upper.startsWith("JAVA") && upper.contains("HOME")) {
                addPath(homes, value);
            }
        });
        for (String variable : List.of("ProgramFiles", "ProgramW6432", "ProgramFiles(x86)")) {
            String programFiles = System.getenv(variable);
            if (programFiles != null) {
                for (String vendor : VENDOR_FOLDERS) {
                    addChildren(homes, Path.of(programFiles, vendor));
                }
            }
        }
        addChildren(homes, Path.of("/usr/lib/jvm"));
        addChildren(homes, Path.of("/opt/java"));
        Path macJvms = Path.of("/Library/Java/JavaVirtualMachines");
        if (Files.isDirectory(macJvms)) {
            try (Stream<Path> children = Files.list(macJvms)) {
                children.forEach(child -> homes.add(child.resolve("Contents/Home")));
            } catch (IOException e) {
                // Not readable - not there.
            }
        }
        addChildren(homes, Path.of(System.getProperty("user.home"), ".jdks"));
        addChildren(homes, managed);
        // A macOS archive keeps the Java under Contents/Home.
        if (Files.isDirectory(managed)) {
            try (Stream<Path> children = Files.list(managed)) {
                children.forEach(child -> homes.add(child.resolve("Contents").resolve("Home")));
            } catch (IOException e) {
                // Not readable - nothing from there.
            }
        }
        return new JavaRuntimes(homes, current);
    }

    public List<Install> installs() {
        return installs;
    }

    /** What a server of this Minecraft version runs on. */
    public static Need need(Version minecraft) {
        if (minecraft.compareTo(Version.of("26")) >= 0) {
            // From 26.1 on (the year-based numbers) Minecraft needs Java 25.
            return new Need(25, Integer.MAX_VALUE, 25, "Java 25");
        }
        if (minecraft.compareTo(Version.of("1.20.5")) >= 0) {
            return new Need(21, Integer.MAX_VALUE, 21, "Java 21");
        }
        if (minecraft.compareTo(Version.of("1.18")) >= 0) {
            return new Need(17, Integer.MAX_VALUE, 17, "Java 17");
        }
        if (minecraft.compareTo(Version.of("1.17")) >= 0) {
            return new Need(16, Integer.MAX_VALUE, 17, Lang.t("Java 16 or 17", "Java 16 или 17"));
        }
        return new Need(8, 11, 8, Lang.t("Java 8 or 11", "Java 8 или 11"));
    }

    /**
     * The same need, narrowed to what the agent of JarProbe loads in: the server of 1.17 runs on Java 16 as well,
     * the agent does not.
     *
     * @return empty - this Minecraft version runs only on a Java the agent cannot be loaded into
     */
    public static Optional<Need> needWithAgent(Version minecraft) {
        Need need = need(minecraft);
        if (need.max() < AGENT_MIN_JAVA) {
            return Optional.empty();
        }
        return Optional.of(new Need(Math.max(need.min(), AGENT_MIN_JAVA), need.max(), need.preferred(), need.label()));
    }

    /**
     * The Java for the server: within the need and the mod's own java range, the preferred version first, then the
     * current Java, then the oldest suitable one.
     *
     * @param allowed the mod's java requirement (Fabric); null - none
     */
    public Optional<Install> pick(Need need, VersionRange allowed) {
        return installs.stream()
                .filter(install -> need.accepts(install.major()))
                .filter(install -> allowed == null || allowed.matches(Version.of(String.valueOf(install.major()))))
                .min(Comparator.comparing((Install install) -> install.major() != need.preferred())
                        .thenComparing(install -> !canonical(install.home()).equals(current))
                        .thenComparingInt(Install::major));
    }

    /** The current Java: for templates whose Minecraft version could not be determined. */
    public Optional<Install> current() {
        return installs.stream().filter(install -> canonical(install.home()).equals(current)).findFirst();
    }

    /** bin/java or bin/java.exe of the folder. */
    public static Path executable(Path home) {
        boolean windows = System.getProperty("os.name").toLowerCase(Locale.ROOT).startsWith("windows");
        return home.resolve("bin").resolve(windows ? "java.exe" : "java");
    }

    /** JAVA_VERSION="17.0.6" is 17, "1.8.0_392" is 8. */
    static Optional<Integer> readMajor(Path home) {
        Path release = home.resolve("release");
        if (!Files.isRegularFile(release) || !Files.isRegularFile(executable(home))) {
            return Optional.empty();
        }
        try {
            Matcher matcher = JAVA_VERSION.matcher(Files.readString(release, StandardCharsets.ISO_8859_1));
            if (!matcher.find()) {
                return Optional.empty();
            }
            Optional<Version> version = Version.parse(matcher.group(1).replace('_', '.'));
            if (version.isEmpty()) {
                return Optional.empty();
            }
            int major = version.get().part(0) == 1 ? version.get().part(1) : version.get().part(0);
            return major > 0 ? Optional.of(major) : Optional.empty();
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    private static void addChildren(List<Path> homes, Path dir) {
        if (!Files.isDirectory(dir)) {
            return;
        }
        try (Stream<Path> children = Files.list(dir)) {
            children.filter(Files::isDirectory).sorted().forEach(homes::add);
        } catch (IOException e) {
            // Not readable - nothing from there.
        }
    }

    private static void addPath(List<Path> homes, String value) {
        if (value == null || value.isBlank()) {
            return;
        }
        try {
            homes.add(Path.of(value.strip()));
        } catch (InvalidPathException e) {
            // Not a folder name - skipped.
        }
    }

    private static Path canonical(Path path) {
        try {
            return path.toRealPath();
        } catch (IOException e) {
            return path.toAbsolutePath().normalize();
        }
    }
}
