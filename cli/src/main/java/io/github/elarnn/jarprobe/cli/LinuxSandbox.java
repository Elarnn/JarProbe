/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.elarnn.jarprobe.cli.loader.ServerMod;
import io.github.elarnn.jarprobe.cli.loader.ServerTemplate;
import io.github.elarnn.jarprobe.cli.loader.TemplateLibrary;
import io.github.elarnn.jarprobe.core.Lang;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import static io.github.elarnn.jarprobe.core.Lang.t;

/** The only host-side executable for this mode is WSL (or the trusted bootstrap on native Ubuntu). */
public final class LinuxSandbox {
    private static final boolean WINDOWS = System.getProperty("os.name").startsWith("Windows");
    private static final int OUTPUT_LIMIT = 24 * 1024 * 1024;
    private static final String READY = "JARPROBE-READY";
    private LinuxSandbox() {}

    public static void prepare(Consumer<String> detail) throws IOException, InterruptedException {
        execute(null, null, null, detail);
    }

    static SandboxWorker.Evidence run(Path target, String hash, Scan.Options options, Consumer<String> detail)
            throws IOException, InterruptedException {
        if (options.clientTemplate() == null && !options.viaServer() && !DynamicRunner.hasMainClass(target)) {
            var skipped = DynamicRunner.Result.skipped(t("No Main-Class. Select loader server mode for a mod.",
                    "Нет Main-Class. Для мода выберите режим сервера загрузчика."));
            return new SandboxWorker.Evidence(skipped.run().inSandbox(), List.of(), List.of(), null);
        }
        String transport = execute(target, hash, options, detail);
        byte[] json;
        try (var gzip = new java.util.zip.GZIPInputStream(new ByteArrayInputStream(Base64.getDecoder().decode(transport)))) {
            int cap = 96 * 1024 * 1024;
            json = gzip.readNBytes(cap + 1);
            if (json.length > cap) throw new IOException("Sandbox response exceeds 96 MiB");
        } catch (IllegalArgumentException ex) { throw new IOException("Invalid sandbox frame",ex); }
        var evidence = new ObjectMapper().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .readValue(json, SandboxWorker.Evidence.class);
        if (evidence == null || evidence.run() == null || !evidence.run().sandbox()
                || (options.clientTemplate() != null) != (evidence.run().client() != null)
                || evidence.run().workDir() != null || evidence.events() == null || evidence.dumps() == null
                || evidence.run().observation() == null || options.viaServer() != (evidence.run().server() != null)
                || (options.viaServer() && (evidence.run().server().officialSite() != null || evidence.run().server().fellBack()))) {
            throw new IOException("Invalid sandbox result");
        }
        return evidence;
    }

    private static String execute(Path target, String hash, Scan.Options options, Consumer<String> detail)
            throws IOException, InterruptedException {
        Path stage = Files.createTempDirectory("jarprobe-isolated-");
        try {
            Path input = Files.createDirectory(stage.resolve("input"));
            try (var script = LinuxSandbox.class.getResourceAsStream("/jarprobe/sandbox.sh")) {
                if (script == null) throw new IOException("Missing sandbox.sh");
                Files.writeString(stage.resolve("sandbox.sh"),
                        new String(script.readAllBytes(), StandardCharsets.UTF_8).replace("\r", ""));
            }
            Path app;
            try {
                app = Path.of(LinuxSandbox.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            } catch (java.net.URISyntaxException e) {
                throw new IOException(e);
            }
            if (!Files.isRegularFile(app)) throw new IOException("Use packaged scanner.jar or jarprobe-gui.jar");
            Files.copy(app, input.resolve("scanner.jar"));
            if (target != null) {
                Path copy = Files.copy(target, input.resolve("target.jar"));
                if (!hash.equals(Scan.digest(copy, "SHA-256"))) throw new IOException("JAR changed during scan");
                if (options.viaServer()) stageServer(copy, input.resolve("server"), options);
                if (options.clientTemplate() != null) {
                    var path = options.clientTemplate();
                    if (!Files.isRegularFile(path.resolve("client.info"))) throw new IOException("Missing client");
                    stageTree(path.toRealPath(), input.resolve("client"));
                }
            }
            detail.accept(t("Preparing Linux sandbox and checking isolation…",
                    "Подготовка Linux и проверка изоляции…"));
            long seconds = options == null ? 20 : options.timeout().toSeconds() + 60;
            String unit = "jarprobe-" + UUID.randomUUID().toString().replace("-", "");
            List<String> args = new ArrayList<>(List.of("/bin/bash", "./sandbox.sh", unit, Long.toString(seconds)));
            if (options == null) args.add("probe");
            else args.addAll(List.of(Long.toString(options.timeout().toSeconds()), options.clientTemplate() == null ? Boolean.toString(options.viaServer()) : "client",
                    Lang.russian() ? "ru" : "en"));
            String response = invoke(stage, unit, args, seconds + 440);
            if (options == null && !response.equals(READY)) throw new IOException("Sandbox probe failed");
            return response;
        } finally {
            try (var paths = Files.walk(stage)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
            }
        }
    }

    /** The server for this mod: the one given in the options or the fitting one of the library. */
    static Path serverTemplate(Path target, Scan.Options options) throws IOException {
        if (options.serverTemplate() != null) return options.serverTemplate();
        ServerMod mod = serverMod(target);
        Path library = options.serverTemplates() == null ? TemplateLibrary.defaultDir() : options.serverTemplates();
        var choice = ServerRunner.chooseTemplate(library, TemplateLibrary.list(library), mod);
        if (choice == null) throw new IOException(TemplateLibrary.missing(library, TemplateLibrary.list(library), mod.requirements()));
        return choice.template().dir();
    }

    private static ServerMod serverMod(Path target) throws IOException {
        return ServerMod.read(target).orElseThrow(() -> new IOException(t("Unknown loader", "Загрузчик не определён")));
    }

    // Only a dedicated, user-selected server template, never the sample directory or user profile.
    private static void stageServer(Path target, Path destination, Scan.Options options) throws IOException {
        ServerMod mod = serverMod(target);
        Path dir = serverTemplate(target, options);
        var template = ServerTemplate.describe(dir).orElseThrow(() -> new IOException("Invalid server template"));
        if (!TemplateLibrary.fits(template, mod.requirements()) || !ServerTemplate.eulaAccepted(dir))
            throw new IOException(t("Check server compatibility and EULA", "Проверьте совместимость сервера и EULA"));
        Path source = dir.toRealPath();
        if (source.getFileName() == null || destination.toAbsolutePath().startsWith(source)) throw new IOException("Invalid template root");
        Path templateDir = destination.resolve(source.getFileName());
        stageTree(source, templateDir);
    }

    private static void stageTree(Path source, Path templateDir) throws IOException {
        Files.walkFileTree(source, new SimpleFileVisitor<>() {
            long bytes;
            @Override public FileVisitResult preVisitDirectory(Path path, BasicFileAttributes attrs) throws IOException {
                if (!path.equals(source) && Set.of("logs","crash-reports","world","backups").contains(path.getFileName().toString()))
                    return FileVisitResult.SKIP_SUBTREE;
                Files.createDirectories(templateDir.resolve(source.relativize(path)));
                return FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult visitFile(Path path, BasicFileAttributes attrs) throws IOException {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
                if (!attrs.isRegularFile() || (bytes += attrs.size()) > 1024L * 1024 * 1024)
                    throw new IOException("Unsafe or oversized template: " + path.getFileName());
                Path copy = Files.copy(path, templateDir.resolve(source.relativize(path)));
                if (path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar") && Signatures.lookup(Scan.digest(copy,"SHA-256")) != null)
                    throw new IOException("Blocked template JAR: " + path.getFileName());
                return FileVisitResult.CONTINUE;
            }
        });
    }

    private static ProcessBuilder command(Path stage, List<String> args) {
        List<String> command = new ArrayList<>();
        if (WINDOWS) command.addAll(List.of(Path.of(System.getenv("SystemRoot"), "System32", "wsl.exe").toString(),
                "--distribution", "Ubuntu", "--cd", stage.toAbsolutePath().toString(), "--exec"));
        command.addAll(args);
        return new ProcessBuilder(command).directory(stage.toFile());
    }

    private static String invoke(Path stage, String unit, List<String> args, long timeout)
            throws IOException, InterruptedException {
        Process process = command(stage, args).start();
        process.getOutputStream().close();
        byte[][] data = new byte[2][];
        Thread out = drain(process.getInputStream(), data, 0, OUTPUT_LIMIT, process);
        Thread err = drain(process.getErrorStream(), data, 1, 65536, process);
        try {
            if (!process.waitFor(timeout, TimeUnit.SECONDS)) throw new IOException("Sandbox timeout");
            out.join(3000);
            err.join(3000);
            if (data[0] == null || data[1] == null) throw new IOException("Sandbox stream lost or too large");
            String stdout = new String(data[0], StandardCharsets.UTF_8).strip();
            if (process.exitValue() != 0) {
                String message = new String(data[1], StandardCharsets.UTF_8).strip();
                if (message.isBlank()) message = stdout.replace("\0", "");
                throw new IOException(t("Check Ubuntu / WSL 2 and systemd. ", "Проверьте Ubuntu / WSL 2 и systemd. ")
                        + message.substring(0, Math.min(message.length(), 600)));
            }
            return stdout;
        } finally {
            if (process.isAlive() || data[0] == null || data[1] == null) {
                process.destroyForcibly();
                Process stop = command(stage, List.of("/usr/bin/systemctl", "--user", "stop", unit + ".service")).start();
                if (!stop.waitFor(6, TimeUnit.SECONDS)) stop.destroyForcibly();
            }
        }
    }

    private static Thread drain(InputStream in, byte[][] data, int index, int limit, Process process) {
        return Thread.ofPlatform().daemon().start(() -> {
            try (in) {
                byte[] bytes = in.readNBytes(limit + 1);
                if (bytes.length > limit) process.destroyForcibly();
                else data[index] = bytes;
            } catch (IOException ignored) {
                // A missing stream is an error, never an empty observation.
            }
        });
    }
}
