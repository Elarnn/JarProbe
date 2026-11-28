/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli.loader.install;

import io.github.elarnn.jarprobe.core.Lang;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.LongConsumer;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Downloads a Java for the server when the machine has none that fits (stage 17d). The same rules as for the server
 * install: only the hardcoded official hosts (see {@link Sources}), only https, nothing happens until the user agreed
 * in the dialog, and the archive is deleted after it is unpacked.
 *
 * What is downloaded is the JRE of Eclipse Temurin: the Adoptium API names the newest build of a major version for this
 * system together with the sha256 of its archive, and the downloaded file must match it. The Java lands in
 * ~/.jarprobe/java/&lt;major&gt;, which {@code JavaRuntimes.discover()} reads like any other installation. It is
 * unpacked aside first: a broken download never becomes a Java that the next scan would pick.
 */
public final class JavaInstaller {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Pattern SHA256 = Pattern.compile("[0-9a-fA-F]{64}");
    /** A JRE is about 50 MB unpacked to about 100: a gigabyte is not one. */
    private static final long MAX_UNPACKED = 1024L * 1024 * 1024;

    private final Sources sources;
    private final Downloads downloads;

    public JavaInstaller(Sources sources) {
        this.sources = sources;
        this.downloads = new Downloads(sources);
    }

    /**
     * What would be downloaded for this major version; only the Adoptium list is read.
     *
     * @param dir the folder of the downloaded Javas (see {@code JavaRuntimes.managedDir()})
     * @return empty - no source of Java builds, or no build for this system and version
     */
    public Optional<JavaDownload> plan(int major, Path dir) throws IOException, InterruptedException {
        String os = system();
        String arch = architecture();
        if (sources.adoptiumAssets() == null || os == null || arch == null) {
            return Optional.empty();
        }
        URI api = URI.create(sources.adoptiumAssets() + major + "/hotspot?architecture=" + arch
                + "&image_type=jre&os=" + os + "&vendor=eclipse");
        String text;
        try {
            text = downloads.text(api);
        } catch (Downloads.Missing e) {
            return Optional.empty();
        }
        for (JsonNode release : JSON.readTree(text)) {
            JsonNode pack = release.path("binary").path("package");
            String link = pack.path("link").asText("");
            String name = pack.path("name").asText("");
            String sha256 = pack.path("checksum").asText("");
            if (link.isEmpty() || !SHA256.matcher(sha256).matches() || !(name.endsWith(".zip") || name.endsWith(".tar.gz"))) {
                continue;
            }
            return Optional.of(new JavaDownload(major, URI.create(link), pack.path("size").asLong(-1),
                    sha256.toLowerCase(Locale.ROOT), release.path("release_name").asText(name),
                    dir.resolve(String.valueOf(major))));
        }
        return Optional.empty();
    }

    /**
     * Downloads the archive, checks it and unpacks the Java.
     *
     * @return the home of the Java: the folder with bin/java
     */
    public Path install(JavaDownload java, Consumer<String> progress) throws IOException, InterruptedException {
        Path target = java.target();
        Path parent = target.toAbsolutePath().getParent();
        Files.createDirectories(parent);
        Path temp = parent.resolve(".jarprobe-java-" + java.major());
        ServerInstaller.deleteTree(temp);
        Files.createDirectories(temp);
        try {
            boolean zip = java.archive().getPath().endsWith(".zip");
            Path archive = temp.resolve(zip ? "java.zip" : "java.tar.gz");
            progress.accept(Lang.t("Downloading Java ", "Скачиваю Java ") + java.major()
                    + Lang.t(" (Eclipse Temurin) from ", " (Eclipse Temurin) с ") + java.host());
            String sha256 = downloads.downloadSha256(java.archive(), archive, percent(java, progress));
            downloads.verifyHash(java.archive(), sha256, java.sha256());
            progress.accept(Lang.t("Unpacking Java ", "Распаковываю Java ") + java.major());
            Path unpacked = temp.resolve("home");
            if (zip) {
                unzip(archive, unpacked);
            } else {
                untar(archive, unpacked);
            }
            ServerInstaller.deleteTree(archive);
            if (!Files.isRegularFile(home(unpacked).resolve("release"))) {
                throw new IOException(Lang.t("The archive " + java.archive() + " has no Java (no release file)",
                        "В архиве " + java.archive() + " нет Java (файла release)"));
            }
            ServerInstaller.deleteTree(target);
            move(unpacked, target);
        } finally {
            // Whether it worked or not, nothing of the download stays aside.
            try {
                ServerInstaller.deleteTree(temp);
            } catch (IOException e) {
                // A leftover in a hidden folder is not worth hiding the real result.
            }
        }
        return home(target);
    }

    /** The folder with bin/java: a macOS archive keeps it under Contents/Home. */
    static Path home(Path dir) {
        Path mac = dir.resolve("Contents").resolve("Home");
        return Files.isRegularFile(mac.resolve("release")) ? mac : dir;
    }

    /** Whether this Java is already there from an earlier download. */
    public static boolean installed(JavaDownload java) {
        return Files.isRegularFile(home(java.target()).resolve("release"));
    }

    private static LongConsumer percent(JavaDownload java, Consumer<String> progress) {
        long[] said = {-1};
        return bytes -> {
            long done = java.bytes() > 0 ? bytes * 100 / java.bytes() : bytes / (1024 * 1024);
            if (done != said[0]) {
                said[0] = done;
                progress.accept(Lang.t("Downloading Java ", "Скачиваю Java ") + java.major() + ": " + done
                        + (java.bytes() > 0 ? "%" : Lang.t(" MB", " МБ")));
            }
        };
    }

    /** The top folder of the archive («jdk-21.0.13+9-jre») is dropped: the Java lies directly in the target. */
    private static Path entryPath(Path root, String name) throws IOException {
        String normalized = name.replace('\\', '/');
        int slash = normalized.indexOf('/');
        String inside = slash < 0 ? "" : normalized.substring(slash + 1);
        if (inside.isEmpty()) {
            return null;
        }
        Path path = root.resolve(inside).normalize();
        if (!path.startsWith(root)) {
            throw new IOException(Lang.t("The Java archive has a path outside the target folder: ",
                    "Архив Java содержит путь за пределами папки назначения: ") + name);
        }
        return path;
    }

    private static void unzip(Path archive, Path root) throws IOException {
        Files.createDirectories(root);
        long total = 0;
        try (ZipInputStream in = new ZipInputStream(Files.newInputStream(archive))) {
            for (ZipEntry entry = in.getNextEntry(); entry != null; entry = in.getNextEntry()) {
                Path path = entryPath(root, entry.getName());
                if (path == null) {
                    continue;
                }
                if (entry.isDirectory()) {
                    Files.createDirectories(path);
                    continue;
                }
                Files.createDirectories(path.getParent());
                total += copy(in, path, MAX_UNPACKED - total);
            }
        }
    }

    /** A tar.gz as the Temurin archives of Linux and macOS are: ustar with pax or GNU long names. */
    private static void untar(Path archive, Path root) throws IOException {
        Files.createDirectories(root);
        long total = 0;
        String longName = null;
        try (InputStream in = new GZIPInputStream(Files.newInputStream(archive))) {
            byte[] header = new byte[512];
            while (in.readNBytes(header, 0, 512) == 512) {
                if (header[0] == 0) {
                    break;
                }
                String name = text(header, 0, 100);
                long size = octal(header, 124, 12);
                char type = header[156] == 0 ? '0' : (char) header[156];
                if (new String(header, 257, 5, StandardCharsets.US_ASCII).equals("ustar")) {
                    String prefix = text(header, 345, 155);
                    if (!prefix.isEmpty()) {
                        name = prefix + "/" + name;
                    }
                }
                if (type == 'L' || type == 'x' || type == 'g') {
                    String body = new String(in.readNBytes((int) size), StandardCharsets.UTF_8);
                    skipPadding(in, size);
                    if (type == 'L') {
                        longName = body.replace("\0", "");
                    } else if (type == 'x') {
                        for (String line : body.split("\n")) {
                            int equals = line.indexOf("path=");
                            if (equals > 0) {
                                longName = line.substring(equals + 5);
                            }
                        }
                    }
                    continue;
                }
                if (longName != null) {
                    name = longName;
                    longName = null;
                }
                Path path = entryPath(root, name);
                if (path == null) {
                    skip(in, size);
                    continue;
                }
                if (type == '5') {
                    Files.createDirectories(path);
                } else if (type == '2') {
                    link(root, path, text(header, 157, 100));
                } else if (type == '0') {
                    Files.createDirectories(path.getParent());
                    total += copy(in, path, size, MAX_UNPACKED - total);
                    skipPadding(in, size);
                    if ((octal(header, 100, 8) & 0100) != 0) {
                        path.toFile().setExecutable(true, false);
                    }
                    continue;
                }
                skip(in, size);
            }
        }
    }

    /** A symbolic link is made only if it points inside the Java; where links are not allowed it is left out. */
    private static void link(Path root, Path path, String target) throws IOException {
        Path resolved = path.getParent().resolve(target).normalize();
        if (!resolved.startsWith(root)) {
            return;
        }
        try {
            Files.createDirectories(path.getParent());
            Files.createSymbolicLink(path, Path.of(target));
        } catch (UnsupportedOperationException | IOException e) {
            // No right to make links: a Java without this link still runs.
        }
    }

    private static long copy(InputStream in, Path path, long limit) throws IOException {
        long written = 0;
        try (var out = Files.newOutputStream(path)) {
            byte[] buffer = new byte[64 * 1024];
            for (int read = in.read(buffer); read > 0; read = in.read(buffer)) {
                written += read;
                if (written > limit) {
                    throw new IOException(tooLarge());
                }
                out.write(buffer, 0, read);
            }
        }
        return written;
    }

    private static long copy(InputStream in, Path path, long size, long limit) throws IOException {
        if (size > limit) {
            throw new IOException(tooLarge());
        }
        try (var out = Files.newOutputStream(path)) {
            byte[] buffer = new byte[64 * 1024];
            long left = size;
            while (left > 0) {
                int read = in.read(buffer, 0, (int) Math.min(buffer.length, left));
                if (read < 0) {
                    throw new IOException(Lang.t("The Java archive breaks off in the middle of the file ", "Архив Java оборван посередине файла ")
                            + path.getFileName());
                }
                out.write(buffer, 0, read);
                left -= read;
            }
        }
        return size;
    }

    private static void skip(InputStream in, long size) throws IOException {
        long left = size + padding(size);
        while (left > 0) {
            long skipped = in.skip(left);
            if (skipped <= 0) {
                if (in.read() < 0) {
                    return;
                }
                skipped = 1;
            }
            left -= skipped;
        }
    }

    private static void skipPadding(InputStream in, long size) throws IOException {
        in.readNBytes((int) padding(size));
    }

    private static long padding(long size) {
        return (512 - size % 512) % 512;
    }

    private static String text(byte[] block, int offset, int length) {
        int end = offset;
        while (end < offset + length && block[end] != 0) {
            end++;
        }
        return new String(block, offset, end - offset, StandardCharsets.UTF_8);
    }

    private static long octal(byte[] block, int offset, int length) {
        String digits = text(block, offset, length).strip();
        return digits.isEmpty() ? 0 : Long.parseLong(digits, 8);
    }

    private static void move(Path from, Path to) throws IOException {
        try {
            Files.move(from, to, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            Files.move(from, to);
        }
    }

    /** The name of the system in the words of the Adoptium API; null - no builds are published for it. */
    static String system() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (os.startsWith("windows")) {
            return "windows";
        }
        if (os.startsWith("mac")) {
            return "mac";
        }
        return os.contains("linux") ? "linux" : null;
    }

    static String architecture() {
        return switch (System.getProperty("os.arch", "").toLowerCase(Locale.ROOT)) {
            case "amd64", "x86_64" -> "x64";
            case "aarch64", "arm64" -> "aarch64";
            default -> null;
        };
    }

    private static String tooLarge() {
        return Lang.t("The Java archive unpacks into too large a volume: the install is cancelled",
                "Архив Java распаковывается в слишком большой объём: установка отменена");
    }
}
