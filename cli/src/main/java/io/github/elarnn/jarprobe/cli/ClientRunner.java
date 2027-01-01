package io.github.elarnn.jarprobe.cli;

import io.github.elarnn.jarprobe.cli.loader.*;
import java.io.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.TimeUnit;
import static io.github.elarnn.jarprobe.core.Lang.t;

/** Runs only inside the verified Linux worker. The private display has no host sockets. */
final class ClientRunner {
    private static final Path CLIENT = Path.of("/input/client");

    static DynamicRunner.Result run(Path input, Duration timeout) throws Exception {
        Path dir = Files.createTempDirectory("jarprobe-client-");
        Path log = dir.resolve("output.log");
        Path events = dir.resolve("events.jsonl");
        Path mods = Files.createDirectory(dir.resolve("mods"));
        var mod = ServerMod.read(input,true).orElseThrow();
        Files.copy(input, mods.resolve("target.jar"));
        Path agent = AgentJar.extractTo(dir);
        var meta = Files.readAllLines(CLIENT.resolve("client.info"));
        var info = new ServerTemplate.Info(CLIENT, LoaderType.FABRIC, Version.of(meta.get(0)), Version.of(meta.get(1)));
        if (mod.requirements().loader() != LoaderType.FABRIC || !TemplateLibrary.fits(info,mod.requirements()))
            throw new IOException("Incompatible Fabric client");
        var deps = ServerDependencies.resolve(info,mod,true);
        for (var dep : deps.additions()) Files.copy(dep,mods.resolve(dep.getFileName()));
        var cp = new ArrayList<String>();
        for (String name : Files.readAllLines(CLIENT.resolve("classpath.txt"))) {
            if (!name.matches("(libraries/)?[a-zA-Z0-9+_.-]+[.]jar") || name.contains(".."))
                throw new IOException("Invalid client classpath");
            cp.add(CLIENT.resolve(name).toString());
        }
        Files.writeString(dir.resolve("options.txt"), "maxFps:10\nrenderDistance:2\nsimulationDistance:5\n"
                + "graphicsMode:0\nsoundCategory_master:0.0\nfullscreen:false\nenableVsync:false\n"
                + "mipmapLevels:0\nonboardAccessibility:false\nskipMultiplayerWarning:false\n");
        var display = new ProcessBuilder("/graphics/bin/Xvfb", ":87", "-screen", "0", "800x600x24",
                "-nolisten", "tcp", "-noreset").redirectErrorStream(true).redirectOutput(dir.resolve("display.log").toFile()).start();
        long start = System.nanoTime();
        boolean ready = false, timedOut = false;
        Integer exit = null;
        var tail = new ArrayDeque<String>();
        try {
            for (int i=0; i<100 && display.isAlive() && !Files.exists(Path.of("/tmp/.X11-unix/X87")); i++)
                Thread.sleep(50);
            if (!display.isAlive() || !Files.exists(Path.of("/tmp/.X11-unix/X87")))
                throw new IOException("Xvfb: " + Files.readString(dir.resolve("display.log")));
            var pb = new ProcessBuilder("/jre/bin/java", "-Xmx1152m", "-XX:ActiveProcessorCount=2",
                    "-Duser.home=/tmp/home", "-Dfabric.gameJarPath.client=/input/client/client.jar",
                    "-cp",String.join(":",cp), "net.fabricmc.loader.impl.launch.knot.KnotClient",
                    "--gameDir",dir.toString(),"--assetsDir","/input/client/assets","--assetIndex",meta.get(2),
                    "--version",meta.get(0),"--width","640","--height","360","--demo",
                    "--username","JarProbe","--accessToken","0","--uuid","00000000000000000000000000000000")
                    .directory(dir.toFile()).redirectErrorStream(true).redirectOutput(log.toFile());
            pb.environment().put("JAVA_TOOL_OPTIONS",AgentJar.toolOptions(agent,"output="+events+AgentJar.langArg(),null));
            Process game = pb.start();
            try (var reader = Files.newBufferedReader(log, java.nio.charset.StandardCharsets.ISO_8859_1)) {
                long firstAtlas = 0;
                long limit = start + timeout.toNanos();
                while (true) {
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
                    if (!game.isAlive()) { exit=game.exitValue(); break; }
                    if (firstAtlas!=0 && System.nanoTime()-firstAtlas>Duration.ofSeconds(5).toNanos()) {
                        ready=true; break;
                    }
                    if (System.nanoTime()>=limit) { timedOut=true; break; }
                    Thread.sleep(300);
                }
            } finally {
                game.destroy();
                if (!game.waitFor(3,TimeUnit.SECONDS)) game.destroyForcibly().waitFor();
            }
        } finally {
            display.destroyForcibly().waitFor();
        }
        var mode = new ScanReport.ClientMode(meta.get(0),meta.get(1),ready,
                deps.summary(CLIENT) + "\n" + String.join("\n",tail));
        var run = new ScanReport.Run(true,null,exit,timedOut,(System.nanoTime()-start)/1_000_000,
                dir.toString(),false,null,null,true,mode);
        return new DynamicRunner.Result(run,AgentEvents.read(events),null);
    }

    static ScanReport.UnverifiedMod problem(ScanReport.Run run) {
        return run.client().ready() ? null : new ScanReport.UnverifiedMod("Fabric",
                run.client().console(), t("Check dependencies and graphics support.", "Проверьте зависимости и поддержку графики."),
                t("Client startup not confirmed", "Запуск клиента не подтверждён"));
    }
}
