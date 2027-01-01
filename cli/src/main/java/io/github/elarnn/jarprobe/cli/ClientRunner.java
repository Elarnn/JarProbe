package io.github.elarnn.jarprobe.cli;

import io.github.elarnn.jarprobe.cli.loader.*;
import io.github.elarnn.jarprobe.cli.loader.install.ClientInstaller;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import static io.github.elarnn.jarprobe.core.Lang.t;

/**
 * Starts a mod in a prepared Fabric client. In the sandbox it runs inside the verified Linux worker, and the private
 * display has no host sockets. A local run opens an ordinary window of the game and isolates nothing.
 */
final class ClientRunner {
    private static final Path CLIENT = Path.of("/input/client");
    private static final Duration GRAPHICS_TIMEOUT = Duration.ofMinutes(1);

    /** The game folder with the mod and its dependencies, and what is needed to start the client in it. */
    private record Game(Path client, Path dir, String minecraft, String loader, String assets,
                        List<String> classpath, String notes) {

        static Game prepare(Path input, Path client, Path dir) throws IOException {
            Path mods = Files.createDirectories(dir.resolve("mods"));
            var mod = ServerMod.read(input,true).orElseThrow(() -> new IOException("Incompatible Fabric client"));
            Files.copy(input, mods.resolve("target.jar"));
            var meta = Files.readAllLines(client.resolve("client.info"));
            var info = new ServerTemplate.Info(client, LoaderType.FABRIC, Version.of(meta.get(0)), Version.of(meta.get(1)));
            if (mod.requirements().loader() != LoaderType.FABRIC || !TemplateLibrary.fits(info,mod.requirements()))
                throw new IOException("Incompatible Fabric client");
            var deps = ServerDependencies.resolve(info,mod,true);
            for (var dep : deps.additions()) Files.copy(dep,mods.resolve(dep.getFileName()));
            var cp = new ArrayList<String>();
            for (String name : Files.readAllLines(client.resolve("classpath.txt"))) {
                if (!name.matches("(libraries/)?[a-zA-Z0-9+_.-]+[.]jar") || name.contains(".."))
                    throw new IOException("Invalid client classpath");
                cp.add(client.resolve(name).toString());
            }
            Files.writeString(dir.resolve("options.txt"), "maxFps:10\nrenderDistance:2\nsimulationDistance:5\n"
                    + "graphicsMode:0\nsoundCategory_master:0.0\nfullscreen:false\nenableVsync:false\n"
                    + "mipmapLevels:0\nonboardAccessibility:false\nskipMultiplayerWarning:false\n");
            return new Game(client, dir, meta.get(0), meta.get(1), meta.get(2), cp, deps.summary(client));
        }

        Process start(List<String> java, Path agent, Path events, Path log) throws IOException {
            var command = new ArrayList<>(java);
            // The game goes headless itself. Set from the start, it lets Fabric exit with an error, not wait in a window.
            command.addAll(List.of("-Xmx1152m", "-XX:ActiveProcessorCount=2", "-Djava.awt.headless=true",
                    "-Dfabric.gameJarPath.client=" + client.resolve("client.jar"),
                    "-cp",String.join(File.pathSeparator,classpath), "net.fabricmc.loader.impl.launch.knot.KnotClient",
                    "--gameDir",dir.toString(),"--assetsDir",client.resolve("assets").toString(),"--assetIndex",assets,
                    "--version",minecraft,"--width","640","--height","360","--demo",
                    "--username","JarProbe","--accessToken","0","--uuid","00000000000000000000000000000000"));
            var pb = new ProcessBuilder(command)
                    .directory(dir.toFile()).redirectErrorStream(true).redirectOutput(log.toFile());
            pb.environment().put("JAVA_TOOL_OPTIONS",AgentJar.toolOptions(agent,"output="+events+AgentJar.langArg(),
                    pb.environment().get("JAVA_TOOL_OPTIONS")));
            Process process = pb.start();
            process.getOutputStream().close();
            return process;
        }

        ScanReport.ClientMode mode(Outcome outcome) {
            return new ScanReport.ClientMode(minecraft, loader, outcome.ready(), notes + "\n" + outcome.tail());
        }
    }

    private record Outcome(boolean ready, boolean timedOut, Integer exit, String tail) {}

    static DynamicRunner.Result run(Path input, Duration timeout) throws Exception {
        Path dir = Files.createTempDirectory("jarprobe-client-");
        Path log = dir.resolve("output.log");
        Path events = dir.resolve("events.jsonl");
        Path agent = AgentJar.extractTo(dir);
        var game = Game.prepare(input, CLIENT, dir);
        var display = new ProcessBuilder("/graphics/bin/Xvfb", ":87", "-screen", "0", "800x600x24",
                "-nolisten", "tcp", "-noreset").redirectErrorStream(true).redirectOutput(dir.resolve("display.log").toFile()).start();
        long start = System.nanoTime();
        Outcome outcome;
        try {
            for (int i=0; i<100 && display.isAlive() && !Files.exists(Path.of("/tmp/.X11-unix/X87")); i++)
                Thread.sleep(50);
            if (!display.isAlive() || !Files.exists(Path.of("/tmp/.X11-unix/X87")))
                throw new IOException("Xvfb: " + Files.readString(dir.resolve("display.log")));
            Process process = game.start(List.of("/jre/bin/java", "-Duser.home=/tmp/home"), agent, events, log);
            try {
                outcome = watch(process, log, start + timeout.toNanos(), Duration.ofSeconds(5), () -> {});
            } finally {
                process.destroy();
                if (!process.waitFor(3,TimeUnit.SECONDS)) process.destroyForcibly().waitFor();
            }
        } finally {
            display.destroyForcibly().waitFor();
        }
        var run = new ScanReport.Run(true,null,outcome.exit(),outcome.timedOut(),(System.nanoTime()-start)/1_000_000,
                dir.toString(),false,null,null,true,game.mode(outcome));
        return new DynamicRunner.Result(run,AgentEvents.read(events),null);
    }

    /**
     * The same run on this machine, with the user's permissions. The run folder keeps the logs, the events and the class
     * dumps; the game folder is deleted, and every process the mod started is killed.
     *
     * @throws IOException the client was not started, and neither was the mod
     */
    static DynamicRunner.Result runLocal(Path input, Path client, Path workRoot, Duration timeout, Consumer<String> status)
            throws IOException, InterruptedException {
        client = client.toAbsolutePath();
        Path java = ClientInstaller.java().orElseThrow(() -> new IOException(t("Java 21 was not found", "Java 21 не найдена")));
        Path workDir = (workRoot == null ? Files.createTempDirectory("jarprobe-client-")
                : Files.createTempDirectory(workRoot, "jarprobe-client-")).toAbsolutePath();
        Path events = workDir.resolve("events.jsonl");
        Path log = workDir.resolve("output.log");
        Path gameDir = workDir.resolve("game");
        boolean started = false;
        try {
            Path agent = AgentJar.extractTo(workDir);
            var game = Game.prepare(input, client, gameDir);
            checkDependencies(gameDir.resolve("mods"));
            status.accept(t("Checking graphics", "Проверка графики"));
            checkGraphics(java, game, workDir.resolve("graphics.log"));
            status.accept("Minecraft " + game.minecraft());
            Instant startedAt = Instant.now();
            long start = System.nanoTime();
            Process process = game.start(List.of(java.toString()), agent, events, log);
            started = true;
            var tree = new ProcessTree(process);
            Outcome outcome;
            try {
                outcome = watch(process, log, start + timeout.toNanos(), ServerRunner.AFTER_READY, tree::refresh);
                if (outcome.exit() != null) {
                    // The mod may have moved on to a JVM of its own and closed the game.
                    Duration left = timeout.minusNanos(System.nanoTime() - start);
                    if (tree.await(left, () -> AgentEvents.pids(events)))
                        outcome = new Outcome(outcome.ready(), true, outcome.exit(), outcome.tail());
                }
            } finally {
                tree.killAll();
                ServerRunner.killLeftovers(events, startedAt);
            }
            long millis = (System.nanoTime()-start)/1_000_000;
            ServerRunner.collect(gameDir, workDir);
            var run = new ScanReport.Run(true,null,outcome.exit(),outcome.timedOut(),millis,
                    workDir.toString(),false,null,null,false,game.mode(outcome));
            return new DynamicRunner.Result(run,AgentEvents.read(events),workDir.resolve(ServerRunner.DUMPS_DIR));
        } finally {
            ServerRunner.deleteTree(started ? gameDir : workDir);
        }
    }

    /** Follows the log until the client has loaded, has closed or the time is up. */
    private static Outcome watch(Process game, Path log, long limit, Duration afterReady, Runnable step)
            throws IOException, InterruptedException {
        var tail = new ArrayDeque<String>();
        long firstAtlas = 0;
        try (var reader = Files.newBufferedReader(log, StandardCharsets.ISO_8859_1)) {
            while (true) {
                step.run();
                String line;
                while (System.nanoTime() < limit && (line=reader.readLine())!=null) {
                    if (line.contains("[jarprobe]") || line.contains("Missing sound for event") || line.stripLeading().startsWith("at ")) continue;
                    if (line.contains("Render thread/INFO") && line.contains("Created:") && line.contains("atlas") && firstAtlas==0)
                        firstAtlas=System.nanoTime();
                    if (!line.isBlank()) {
                        if (tail.size()==25) tail.removeFirst();
                        tail.add(line.substring(0,Math.min(400,line.length())));
                    }
                }
                String text = String.join("\n",tail);
                if (!game.isAlive()) return new Outcome(false, false, game.exitValue(), text);
                if (firstAtlas!=0 && System.nanoTime()-firstAtlas>afterReady.toNanos()) return new Outcome(true, false, null, text);
                if (System.nanoTime()>=limit) return new Outcome(false, true, null, text);
                Thread.sleep(300);
            }
        }
    }

    /** The sandbox contains a malicious dependency, this machine does not. */
    private static void checkDependencies(Path mods) throws IOException {
        try (var jars = Files.list(mods)) {
            for (Path jar : jars.toList()) {
                if (Signatures.lookup(Scan.digest(jar, "SHA-256")) != null)
                    throw new IOException(t("Blocked dependency by SHA-256: ", "Зависимость заблокирована по SHA-256: ") + jar.getFileName());
            }
        }
    }

    private static void checkGraphics(Path java, Game game, Path log) throws IOException, InterruptedException {
        String app;
        try {
            app = Path.of(GraphicsProbe.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
        } catch (java.net.URISyntaxException e) {
            throw new IOException(e);
        }
        Process probe = new ProcessBuilder(java.toString(), "-cp",
                String.join(File.pathSeparator, game.classpath()) + File.pathSeparator + app, GraphicsProbe.class.getName())
                .directory(game.dir().toFile()).redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try {
            probe.waitFor(GRAPHICS_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
        } finally {
            probe.destroyForcibly().waitFor(5, TimeUnit.SECONDS);
        }
        String said = Files.readString(log, StandardCharsets.ISO_8859_1).strip();
        if (said.contains(GraphicsProbe.READY)) return;
        throw new IOException(t("Minecraft needs OpenGL 3.2, and this system does not offer it. In a virtual machine turn on "
                        + "3D acceleration in the display settings and install the guest additions. ",
                "Для Minecraft нужен OpenGL 3.2, а в этой системе его нет. В виртуальной машине включите 3D-ускорение "
                        + "в настройках дисплея и установите дополнения гостевой ОС. ")
                + said.lines().filter(line -> line.startsWith("GLFW ")).findFirst().orElse(""));
    }

    static ScanReport.UnverifiedMod problem(ScanReport.Run run) {
        return run.client().ready() ? null : new ScanReport.UnverifiedMod("Fabric",
                run.client().console(), t("Check dependencies and graphics support.", "Проверьте зависимости и поддержку графики."),
                t("Client startup not confirmed", "Запуск клиента не подтверждён"));
    }
}
