package io.github.elarnn.jarprobe.cli;

import io.github.elarnn.jarprobe.cli.loader.FabricEnvironment;
import io.github.elarnn.jarprobe.cli.loader.ForgeEnvironment;
import io.github.elarnn.jarprobe.cli.loader.LoaderEnvironment;
import io.github.elarnn.jarprobe.cli.loader.LoaderType;
import io.github.elarnn.jarprobe.cli.loader.ModLoaderDetector;
import io.github.elarnn.jarprobe.cli.loader.ServerTemplate;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Runs a mod inside a copy of its loader's server (stage 17): unlike {@link DynamicRunner}, the mod's code is really
 * called by Fabric/Forge/NeoForge. This is not a sandbox either: the server and the mod run with the user's privileges.
 *
 * The template prepared by the user is never run or changed: a copy of it is made inside the run folder and deleted
 * at the end. The run folder keeps the same things as an ordinary run: agent.jar, events.jsonl, output.log (the
 * server console) and jarprobe-dumps.
 *
 * Anything that prevents the server run is an {@link Unavailable}: the scan then falls back to the ordinary run
 * and says so in the report.
 */
final class ServerRunner {

    static final String DUMPS_DIR = "jarprobe-dumps";

    /** The line a vanilla server prints when the world is loaded, under every loader: Done (12.345s)! For help... */
    private static final Pattern READY = Pattern.compile("Done \\(\\d+[.,]?\\d*s\\)!");
    /** After the server is ready, mods still get time for what they do on the first ticks. */
    private static final Duration AFTER_READY = Duration.ofSeconds(10);
    private static final Duration POLL_INTERVAL = Duration.ofMillis(200);

    /** The server run is impossible; the message says why, in the words of the report. */
    static final class Unavailable extends Exception {

        Unavailable(String message) {
            super(message);
        }
    }

    record Outcome(DynamicRunner.Result result, ScanReport.ServerMode mode) {
    }

    private final Path workRoot;

    /** @param workRoot where to create the run folder; null - the system temp folder */
    ServerRunner(Path workRoot) {
        this.workRoot = workRoot;
    }

    Outcome run(Path target, Path template, Duration timeout, boolean hideVm)
            throws Unavailable, IOException, InterruptedException {
        LoaderType loader = check(target, template);

        Path workDir = workRoot == null
                ? Files.createTempDirectory("jarprobe-run-")
                : Files.createTempDirectory(workRoot, "jarprobe-run-");
        Path agent = AgentJar.extractTo(workDir);
        Path events = workDir.resolve("events.jsonl");
        LoaderEnvironment env = loader == LoaderType.FABRIC
                ? new FabricEnvironment(template, workDir)
                : new ForgeEnvironment(template, workDir);

        Instant startedAt = Instant.now();
        long start = System.nanoTime();
        try {
            env.prepareServerCopy();
            env.installMod(target);
            env.configureAgent(agent, events, hideVm ? "hideVm=1" : null);
            env.start();
        } catch (IOException e) {
            env.stop();
            deleteTree(env.workDir());
            deleteTree(workDir);
            throw new Unavailable("Сервер " + loader.title() + " не удалось запустить: " + e.getMessage());
        }

        boolean ready;
        Integer exitCode;
        try {
            ready = awaitReady(env, timeout);
            // Exit code only if the server finished on its own, before we stopped it.
            exitCode = env.exitCode().orElse(null);
        } finally {
            // Normal end, timeout or scan cancellation: neither the server nor what it started may stay alive.
            env.stop();
            killLeftovers(events, startedAt);
            collect(env.workDir(), workDir);
            deleteTree(env.workDir());
        }
        long durationMillis = Duration.ofNanos(System.nanoTime() - start).toMillis();
        boolean timedOut = !ready && exitCode == null;

        ScanReport.Run run = new ScanReport.Run(true, null, exitCode, timedOut, durationMillis,
                workDir.toAbsolutePath().toString(), hideVm);
        ScanReport.ServerMode mode = new ScanReport.ServerMode(loader.title(),
                template.toAbsolutePath().toString(), ready, null);
        return new Outcome(new DynamicRunner.Result(run, AgentEvents.read(events), workDir.resolve(DUMPS_DIR)), mode);
    }

    /** Everything that can be checked before anything is copied or started; the loaders must match exactly. */
    private static LoaderType check(Path target, Path template) throws Unavailable, IOException {
        if (template == null) {
            throw new Unavailable("Не задан шаблон сервера (флаг --server-template или выбор папки в окне)");
        }
        if (!Files.isDirectory(template)) {
            throw new Unavailable("Папка шаблона сервера не найдена: " + template.toAbsolutePath());
        }
        Optional<LoaderType> mod = ModLoaderDetector.detect(target);
        if (mod.isEmpty()) {
            String kind = ModLoaderDetector.describe(target).map(name -> " (" + name + ")").orElse("");
            throw new Unavailable("Jar не является модом Fabric, Forge или NeoForge" + kind
                    + ": на сервере загрузчика запускаются только такие моды");
        }
        Optional<LoaderType> server = ServerTemplate.detect(template);
        if (server.isEmpty()) {
            throw new Unavailable("В папке " + template.toAbsolutePath() + " нет подготовленного сервера Fabric, Forge "
                    + "или NeoForge (нужен fabric-server-launch.jar либо run-скрипт и libraries/ установщика Forge/NeoForge)");
        }
        if (server.get() != mod.get()) {
            throw new Unavailable("Мод для " + mod.get().title() + ", а шаблон — сервер " + server.get().title()
                    + ": загрузчик мода должен совпадать с загрузчиком шаблона");
        }
        if (!ServerTemplate.eulaAccepted(template)) {
            throw new Unavailable("В шаблоне сервера нет eula.txt с eula=true: примите лицензию Minecraft в шаблоне "
                    + "сами, JarProbe её не принимает");
        }
        return mod.get();
    }

    /**
     * Waits until the server is ready and then AFTER_READY more, or until it exits, or until the timeout.
     *
     * @return whether the server reached its ready line
     */
    private static boolean awaitReady(LoaderEnvironment env, Duration timeout) throws InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        Path log = env.workDir().resolve("output.log");
        LogReader reader = new LogReader(log);
        boolean ready = false;
        while (env.exitCode().isEmpty()) {
            long now = System.nanoTime();
            if (!ready && reader.sawReady()) {
                ready = true;
                deadline = Math.min(deadline, now + AFTER_READY.toNanos());
            }
            if (now >= deadline) {
                break;
            }
            Thread.sleep(POLL_INTERVAL.toMillis());
        }
        return ready || reader.sawReady();
    }

    /** Reads the growing log in portions: a real server writes hundreds of kilobytes while it starts. */
    private static final class LogReader {

        /** The end of the previous portion: the ready line may be split between two reads. */
        private static final int OVERLAP = 64;

        private final Path log;
        private long position;
        private String carry = "";

        LogReader(Path log) {
            this.log = log;
        }

        boolean sawReady() {
            String fresh = readTail(log, position);
            if (fresh.isEmpty()) {
                return false;
            }
            position += fresh.length();
            String text = carry + fresh;
            carry = text.substring(Math.max(0, text.length() - OVERLAP));
            return READY.matcher(text).find();
        }
    }

    /** The log from the given byte on; ISO-8859-1 keeps one character per byte, and the ready line is ASCII. */
    private static String readTail(Path log, long from) {
        try (RandomAccessFile file = new RandomAccessFile(log.toFile(), "r")) {
            long length = file.length();
            if (length <= from) {
                return "";
            }
            byte[] bytes = new byte[(int) Math.min(length - from, 4 * 1024 * 1024)];
            file.seek(from);
            file.readFully(bytes);
            return new String(bytes, StandardCharsets.ISO_8859_1);
        } catch (IOException e) {
            return "";
        }
    }

    /** Processes the agent saw in this run (child JVMs of the mod) that outlived the server. */
    private static void killLeftovers(Path events, Instant startedAt) {
        for (long pid : AgentEvents.pids(events)) {
            if (pid == ProcessHandle.current().pid()) {
                continue;
            }
            // A pid can be reused by an unrelated process: only those started after the run began are ours.
            ProcessHandle.of(pid)
                    .filter(ProcessHandle::isAlive)
                    .filter(handle -> handle.info().startInstant().map(at -> !at.isBefore(startedAt)).orElse(false))
                    .ifPresent(ProcessHandle::destroyForcibly);
        }
    }

    /** The server console and the class dumps leave the copy before it is deleted. */
    private static void collect(Path serverCopy, Path workDir) {
        if (serverCopy == null) {
            return;
        }
        try {
            Path log = serverCopy.resolve("output.log");
            if (Files.isRegularFile(log)) {
                Files.copy(log, workDir.resolve("output.log"), StandardCopyOption.REPLACE_EXISTING);
            }
            Path dumps = serverCopy.resolve(DUMPS_DIR);
            if (Files.isDirectory(dumps)) {
                try (Stream<Path> paths = Files.walk(dumps)) {
                    for (Path path : paths.toList()) {
                        Path dest = workDir.resolve(DUMPS_DIR).resolve(dumps.relativize(path).toString());
                        if (Files.isDirectory(path)) {
                            Files.createDirectories(dest);
                        } else {
                            Files.copy(path, dest, StandardCopyOption.REPLACE_EXISTING);
                        }
                    }
                }
            }
        } catch (IOException e) {
            // What could not be copied stays unanalyzed; the findings of the agent are already in events.jsonl.
        }
    }

    /** Best effort: a file still held by a dying process on Windows is tried once more a moment later. */
    private static void deleteTree(Path dir) throws InterruptedException {
        if (dir == null || !Files.exists(dir)) {
            return;
        }
        for (int attempt = 0; attempt < 3 && Files.exists(dir); attempt++) {
            if (attempt > 0) {
                Thread.sleep(500);
            }
            try (Stream<Path> paths = Files.walk(dir)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                    Files.deleteIfExists(path);
                }
            } catch (IOException e) {
                // Next attempt.
            }
        }
    }
}
