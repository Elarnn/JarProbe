/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli;

import io.github.elarnn.jarprobe.cli.loader.FabricEnvironment;
import io.github.elarnn.jarprobe.cli.loader.ForgeEnvironment;
import io.github.elarnn.jarprobe.cli.loader.JavaRuntimes;
import io.github.elarnn.jarprobe.cli.loader.LoaderEnvironment;
import io.github.elarnn.jarprobe.cli.loader.LoaderType;
import io.github.elarnn.jarprobe.cli.loader.ModLoaderDetector;
import io.github.elarnn.jarprobe.cli.loader.ModRequirements;
import io.github.elarnn.jarprobe.cli.loader.ServerTemplate;
import io.github.elarnn.jarprobe.cli.loader.ServerMod;
import io.github.elarnn.jarprobe.cli.loader.ServerDependencies;
import io.github.elarnn.jarprobe.cli.loader.TemplateLibrary;
import io.github.elarnn.jarprobe.cli.loader.Version;
import io.github.elarnn.jarprobe.cli.loader.install.InstallPlan;
import io.github.elarnn.jarprobe.cli.loader.install.ServerInstaller;
import io.github.elarnn.jarprobe.core.Lang;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Runs a mod inside a copy of its loader's server (stage 17): unlike {@link DynamicRunner}, the mod's code is really
 * called by Fabric/Forge/NeoForge. This is not a sandbox either: the server and the mod run with the user's privileges.
 *
 * The template is either given explicitly or taken from the library of templates (stage 17b): the newest one that
 * fits the requirements of the mod. When the library has nothing fitting, the server can be installed on the spot
 * (stage 17c) - only with the user's consent, see {@link ServerInstaller}. The server runs on the Java its
 * Minecraft version needs.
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
    /** How much of the console the report keeps when the server did not get ready. */
    private static final int CONSOLE_LINES = 25;
    private static final int CONSOLE_CHARS = 4000;

    /**
     * The server run is impossible; the message says why, in the words of the report. officialSite is set when
     * the user lacks a fitting server: there they download the installer.
     */
    static final class BlockedDependency extends IOException {
        BlockedDependency(String message) { super(message); }
    }

    static final class Unavailable extends Exception {

        private final String officialSite;

        Unavailable(String message) {
            this(message, null);
        }

        Unavailable(String message, String officialSite) {
            super(message);
            this.officialSite = officialSite;
        }

        String officialSite() {
            return officialSite;
        }
    }

    /** What will be run: the template, why it, and on which Java (javaHome null - the Java of JarProbe). */
    private record Plan(ServerTemplate.Info template, String choice, Path javaHome, String java, ServerDependencies dependencies) {
    }

    record Outcome(DynamicRunner.Result result, ScanReport.ServerMode mode) {
    }

    private final Path workRoot;
    private final ServerInstaller installer;

    /** @param workRoot where to create the run folder; null - the system temp folder */
    ServerRunner(Path workRoot) {
        this(workRoot, ServerInstaller.official());
    }

    ServerRunner(Path workRoot, ServerInstaller installer) {
        this.workRoot = workRoot;
        this.installer = installer;
    }

    /**
     * @param progress the scan steps: the install of a server, then the run
     * @param detail   what is happening inside a step - the download and the official installer take minutes
     */
    Outcome run(Path target, Scan.Options options, Consumer<Scan.Phase> progress, Consumer<String> detail)
            throws Unavailable, IOException, InterruptedException {
        Plan plan = plan(target, options, progress, detail);
        Duration timeout = options.timeout();
        boolean hideVm = options.hideVm();
        progress.accept(Scan.Phase.DYNAMIC_RUN);
        LoaderType loader = plan.template().loader();
        Path chosen = plan.template().dir();

        Path workDir = workRoot == null
                ? Files.createTempDirectory("jarprobe-run-")
                : Files.createTempDirectory(workRoot, "jarprobe-run-");
        Path agent = AgentJar.extractTo(workDir);
        Path events = workDir.resolve("events.jsonl");
        LoaderEnvironment env = loader == LoaderType.FABRIC
                ? new FabricEnvironment(chosen, workDir, plan.javaHome())
                : new ForgeEnvironment(chosen, workDir, plan.javaHome());

        Instant startedAt = Instant.now();
        long start = System.nanoTime();
        try {
            env.prepareServerCopy();
            Path mods = Files.createDirectories(env.workDir().resolve("mods"));
            for (Path old : plan.dependencies().replaced()) Files.deleteIfExists(mods.resolve(old));
            env.installMod(target);
            int index = 0;
            for (Path dependency : plan.dependencies().additions()) {
                Path copy = mods.resolve(dependency.getFileName());
                while (Files.exists(copy)) {
                    copy = mods.resolve("jarprobe-dependency-" + (++index) + ".jar");
                }
                Files.copy(dependency, copy);
                if (Signatures.lookup(Scan.digest(copy, "SHA-256")) != null) {
                    deleteTree(workDir);
                    throw new BlockedDependency(Lang.t("Blocked dependency by SHA-256: ",
                            "Зависимость заблокирована по SHA-256: ") + dependency.getFileName());
                }
            }
            String extra = (hideVm ? "hideVm=1" : "") + AgentJar.langArg();
            env.configureAgent(agent, events, extra.isEmpty() ? null : extra.replaceFirst("^,", ""));
            env.start();
        } catch (BlockedDependency e) {
            throw e;
        } catch (IOException e) {
            env.stop();
            deleteTree(env.workDir());
            deleteTree(workDir);
            throw new Unavailable(Lang.t("The " + loader.title() + " server could not be started: ",
                    "Сервер " + loader.title() + " не удалось запустить: ") + e.getMessage());
        }

        boolean ready;
        Integer exitCode;
        String console = null;
        try {
            ready = awaitReady(env, timeout);
            // Exit code only if the server finished on its own, before we stopped it.
            exitCode = env.exitCode().orElse(null);
        } finally {
            // Normal end, timeout or scan cancellation: neither the server nor what it started may stay alive.
            env.stop();
            killLeftovers(events, startedAt);
            // Read before the copy is deleted: what the server said goes into the report itself.
            console = consoleTail(env.workDir());
            collect(env.workDir(), workDir);
            deleteTree(env.workDir());
        }
        long durationMillis = Duration.ofNanos(System.nanoTime() - start).toMillis();
        boolean timedOut = !ready && exitCode == null;

        ScanReport.Run run = new ScanReport.Run(true, null, exitCode, timedOut, durationMillis,
                workDir.toAbsolutePath().toString(), hideVm);
        ScanReport.ServerMode mode = new ScanReport.ServerMode(loader.title(), chosen.toAbsolutePath().toString(),
                ready, null, text(plan.template().minecraft()), text(plan.template().loaderVersion()), plan.java(),
                plan.choice(), null, ready ? null : console(console, exitCode));
        return new Outcome(new DynamicRunner.Result(run, AgentEvents.read(events), workDir.resolve(DUMPS_DIR)), mode);
    }

    /** Everything that can be checked before anything is copied or started; the loaders must match exactly. */
    private Plan plan(Path target, Scan.Options options, Consumer<Scan.Phase> progress, Consumer<String> detail)
            throws Unavailable, IOException, InterruptedException {
        Path template = options.serverTemplate();
        Optional<ServerMod> read = ServerMod.read(target);
        if (read.isEmpty()) {
            String kind = ModLoaderDetector.describe(target).map(name -> " (" + name + ")").orElse("");
            throw new Unavailable(Lang.t("The jar is not a Fabric, Forge or NeoForge mod" + kind
                            + ": only such mods run on a loader server",
                    "Jar не является модом Fabric, Forge или NeoForge" + kind
                            + ": на сервере загрузчика запускаются только такие моды"));
        }
        ServerMod metadata = read.get();
        ModRequirements mod = metadata.requirements();
        ServerTemplate.Info info;
        String choice;
        if (template != null) {
            info = explicit(template, mod);
            choice = Lang.t("The template was given explicitly (", "Шаблон задан явно (") + info.title() + "): " + TemplateLibrary.requirements(mod);
        } else {
            Path dir = options.serverTemplates() == null ? TemplateLibrary.defaultDir() : options.serverTemplates();
            List<ServerTemplate.Info> templates = TemplateLibrary.list(dir);
            TemplateLibrary.Choice chosen = chooseTemplate(dir, templates, metadata);
            if (chosen == null) {
                chosen = install(mod, dir, templates, options, progress, detail);
            }
            info = chosen.template();
            choice = chosen.reason();
        }
        if (!ServerTemplate.eulaAccepted(info.dir())) {
            throw new Unavailable(Lang.t("The server template " + info.dir().toAbsolutePath() + " has no eula.txt "
                            + "with eula=true: accept the Minecraft licence in the template yourself, JarProbe does not "
                            + "accept it",
                    "В шаблоне сервера " + info.dir().toAbsolutePath() + " нет eula.txt с eula=true: "
                            + "примите лицензию Minecraft в шаблоне сами, JarProbe её не принимает"));
        }
        ServerDependencies dependencies = ServerDependencies.resolve(info, metadata);
        mod = dependencies.withJavaRequirements(mod);
        String note = dependencies.summary(info.dir());
        if (!note.isEmpty()) {
            detail.accept(note);
            choice += ". " + note;
        }
        return java(info, choice, mod, runtimes(info, mod, options, progress, detail),
                options.installServer() && options.minecraftEulaAccepted(), dependencies);
    }

    static TemplateLibrary.Choice chooseTemplate(Path dir, List<ServerTemplate.Info> templates, ServerMod target)
            throws IOException {
        ModRequirements mod = target.requirements();
        var compatible = new ArrayList<ServerTemplate.Info>();
        int minimum = Integer.MAX_VALUE;
        for (var candidate : templates) {
            if (!TemplateLibrary.fits(candidate, mod) || !ServerTemplate.eulaAccepted(candidate.dir())) continue;
            int missing = ServerDependencies.resolve(candidate, target).unresolved().size();
            if (missing < minimum) {
                minimum = missing;
                compatible.clear();
            }
            if (missing == minimum) compatible.add(candidate);
        }
        if (compatible.isEmpty()) return TemplateLibrary.choose(dir, templates, mod).orElse(null);
        var chosen = TemplateLibrary.choose(dir, compatible, mod).orElseThrow();
        var newest = TemplateLibrary.choose(dir, templates, mod).orElseThrow();
        if (newest.template().equals(chosen.template())) return newest;
        return new TemplateLibrary.Choice(chosen.template(), chosen.reason() +
                Lang.t(". Prioritized accepted EULA and dependency compatibility",
                        ". Приоритет у шаблонов с принятой EULA и подходящими зависимостями"));
    }

    /**
     * The Javas of this machine. When none fits the server and the user allowed the install (and accepted the
     * EULA), the official build of Temurin is downloaded first and the Javas are read again.
     */
    private JavaRuntimes runtimes(ServerTemplate.Info info, ModRequirements mod, Scan.Options options,
                                  Consumer<Scan.Phase> progress, Consumer<String> detail)
            throws Unavailable, InterruptedException {
        JavaRuntimes runtimes = JavaRuntimes.discover(installer.javaDir());
        if (!options.installServer() || !options.minecraftEulaAccepted() || info.minecraft() == null) {
            return runtimes;
        }
        Optional<JavaRuntimes.Need> need = JavaRuntimes.needWithAgent(info.minecraft());
        if (need.isEmpty() || runtimes.pick(need.get(), mod.java().range()).isPresent()) {
            return runtimes;
        }
        progress.accept(Scan.Phase.SERVER_INSTALL);
        detail.accept(Lang.t("No fitting Java, downloading Eclipse Temurin",
                "Подходящей Java нет, скачиваю Eclipse Temurin"));
        try {
            installer.installJava(need.get(), mod, detail);
        } catch (IOException | RuntimeException e) {
            throw new Unavailable(Lang.t("The Minecraft " + info.minecraft() + " server needs " + need.get().label()
                            + ", and Java could not be downloaded: ",
                    "Серверу Minecraft " + info.minecraft() + " нужна " + need.get().label()
                            + ", а скачать Java не удалось: ") + e.getMessage(), mod.loader().officialSite());
        }
        return JavaRuntimes.discover(installer.javaDir());
    }

    /**
     * Stage 17c: the library has nothing that fits. JarProbe offers to install the server itself - and does it only
     * when the user allowed the install and accepted the Minecraft EULA. Anything else is an {@link Unavailable}
     * with the official site, as before: the user installs the server themselves.
     */
    private TemplateLibrary.Choice install(ModRequirements mod, Path library, List<ServerTemplate.Info> templates,
                                           Scan.Options options, Consumer<Scan.Phase> progress,
                                           Consumer<String> detail)
            throws Unavailable, InterruptedException {
        String missing = TemplateLibrary.missing(library, templates, mod);
        if (!options.installServer()) {
            throw new Unavailable(missing + Lang.t(". JarProbe can install such a server itself, but only with your "
                    + "consent: the flags --install-server --accept-minecraft-eula (in the window - the \"Install "
                    + "server\" button)", ". JarProbe может установить такой сервер сам, но только по вашему "
                    + "согласию: флаги --install-server --accept-minecraft-eula (в окне — кнопка «Установить "
                    + "сервер»)"), mod.loader().officialSite());
        }
        if (!options.minecraftEulaAccepted()) {
            throw new Unavailable(missing + Lang.t(". No automatic install: the Minecraft licence (EULA) is not "
                            + "accepted, without the flag --accept-minecraft-eula JarProbe downloads nothing",
                    ". Автоматическая установка не выполнена: лицензия Minecraft (EULA) "
                            + "не принята, без флага --accept-minecraft-eula JarProbe ничего не скачивает"),
                    mod.loader().officialSite());
        }
        progress.accept(Scan.Phase.SERVER_INSTALL);
        detail.accept(Lang.t("Reading the official version lists of ", "Смотрю официальные списки версий ")
                + mod.loader().title());
        InstallPlan plan;
        try {
            plan = installer.plan(mod, library, JavaRuntimes.discover(installer.javaDir()))
                    .orElseThrow(() -> new Unavailable(missing + Lang.t(". The official version lists have no "
                                    + mod.loader().title() + " server that would fit the mod's requirements and the "
                                    + "Java of this machine", ". В официальных списках версий нет сервера "
                                    + mod.loader().title() + ", который подошёл бы требованиям мода и Java этой машины"),
                            mod.loader().officialSite()));
        } catch (IOException e) {
            throw new Unavailable(missing + Lang.t(". The official version lists are unavailable: ",
                    ". Официальные списки версий недоступны: ") + e.getMessage(),
                    mod.loader().officialSite());
        }
        try {
            ServerTemplate.Info info = installer.install(plan, true, detail);
            return new TemplateLibrary.Choice(info, plan.describe() + "; " + TemplateLibrary.requirements(mod));
        } catch (IOException | RuntimeException e) {
            throw new Unavailable(missing + Lang.t(". The automatic install failed: ", ". Автоматическая установка не удалась: ")
                    + e.getMessage(),
                    mod.loader().officialSite());
        }
    }

    /** The template given by the user: it has to be a server of the mod's loader and fit its versions. */
    private static ServerTemplate.Info explicit(Path template, ModRequirements mod) throws Unavailable, IOException {
        if (!Files.isDirectory(template)) {
            throw new Unavailable(Lang.t("The server template folder was not found: ", "Папка шаблона сервера не найдена: ")
                    + template.toAbsolutePath());
        }
        Optional<ServerTemplate.Info> described = ServerTemplate.describe(template);
        if (described.isEmpty()) {
            throw new Unavailable(Lang.t("The folder " + template.toAbsolutePath() + " has no prepared Fabric, Forge "
                            + "or NeoForge server (fabric-server-launch.jar or the run script and libraries/ of the "
                            + "Forge/NeoForge installer are needed)",
                    "В папке " + template.toAbsolutePath() + " нет подготовленного сервера Fabric, Forge или NeoForge "
                            + "(нужен fabric-server-launch.jar либо run-скрипт и libraries/ установщика Forge/NeoForge)"));
        }
        ServerTemplate.Info info = described.get();
        if (info.loader() != mod.loader()) {
            throw new Unavailable(Lang.t("The mod is for " + mod.loader().title() + ", and the template is a "
                            + info.loader().title() + " server: the loader of the mod must match the loader of the template",
                    "Мод для " + mod.loader().title() + ", а шаблон — сервер " + info.loader().title()
                            + ": загрузчик мода должен совпадать с загрузчиком шаблона"), mod.loader().officialSite());
        }
        if (!TemplateLibrary.fits(info, mod)) {
            throw new Unavailable(Lang.t("The template " + template.toAbsolutePath() + " is " + info.title()
                    + ", and needed is ", "Шаблон " + template.toAbsolutePath() + " — " + info.title() + ", а нужен ")
                    + TemplateLibrary.needed(mod), mod.loader().officialSite());
        }
        return info;
    }

    /**
     * The Java for the server: the one its Minecraft version needs and the agent loads in. A template whose
     * Minecraft version is unknown runs on the Java of JarProbe.
     */
    private static Plan java(ServerTemplate.Info info, String choice, ModRequirements mod, JavaRuntimes runtimes,
                             boolean mayDownload, ServerDependencies dependencies) throws Unavailable {
        if (info.minecraft() == null) {
            int major = Runtime.version().feature();
            if (!mod.java().allows(Version.of(String.valueOf(major)))) {
                throw new Unavailable(Lang.t("The mod requires Java " + mod.java().describe() + ", and the Minecraft "
                                + "version of the template is unknown, so the server would run on Java " + major
                                + ", which JarProbe runs on",
                        "Мод требует Java " + mod.java().describe() + ", а версия Minecraft шаблона "
                                + "не определена и сервер запускался бы на Java " + major + ", на которой работает JarProbe"));
            }
            return new Plan(info, choice, null, "Java " + major + Lang.t(" (JarProbe runs on it: the Minecraft "
                    + "version of the template is unknown)", " (на ней работает JarProbe: версия Minecraft "
                    + "шаблона не определена)"), dependencies);
        }
        JavaRuntimes.Need need = JavaRuntimes.need(info.minecraft());
        Optional<JavaRuntimes.Need> forAgent = JavaRuntimes.needWithAgent(info.minecraft());
        if (forAgent.isEmpty()) {
            throw new Unavailable(Lang.t("Minecraft " + info.minecraft() + " runs on " + need.label() + ", and the "
                            + "JarProbe agent loads only into Java " + JavaRuntimes.AGENT_MIN_JAVA + " and newer: a "
                            + "server of this version is not checked in this mode",
                    "Minecraft " + info.minecraft() + " работает на " + need.label() + ", а агент "
                            + "JarProbe загружается только в Java " + JavaRuntimes.AGENT_MIN_JAVA + " и новее: сервер "
                            + "такой версии в этом режиме не проверяется"));
        }
        Optional<JavaRuntimes.Install> picked = runtimes.pick(forAgent.get(), mod.java().range());
        if (picked.isEmpty()) {
            List<String> found = runtimes.installs().stream()
                    .map(install -> "Java " + install.major() + " (" + install.home() + ")")
                    .toList();
            String foundList = found.isEmpty() ? Lang.t("none", "ни одной") : String.join(", ", found);
            throw new Unavailable(Lang.russian()
                    ? "Серверу Minecraft " + info.minecraft() + " нужна " + need.label()
                    + (mod.java().declared() ? ", мод требует Java " + mod.java().describe() : "")
                    + ", а подходящей Java на этой машине нет (найдены: " + foundList
                    + (mayDownload
                    ? "). Скачать её не получилось: у Adoptium нет сборки для этой машины"
                    : "). Установите её, укажите её папку в JAVA_HOME или разрешите JarProbe скачать Eclipse "
                    + "Temurin сам: флаги --install-server --accept-minecraft-eula")
                    : "The Minecraft " + info.minecraft() + " server needs " + need.label()
                    + (mod.java().declared() ? ", the mod requires Java " + mod.java().describe() : "")
                    + ", and this machine has no fitting Java (found: " + foundList
                    + (mayDownload
                    ? "). It could not be downloaded: Adoptium has no build for this machine"
                    : "). Install it, put its folder into JAVA_HOME or let JarProbe download Eclipse Temurin "
                    + "itself: the flags --install-server --accept-minecraft-eula"));
        }
        JavaRuntimes.Install install = picked.get();
        String java = "Java " + install.major() + " (" + install.home().toAbsolutePath() + ")"
                + (install.major() > need.preferred()
                ? Lang.t(" - the server of this version needs " + need.label() + ", the machine has none, a newer "
                        + "one was taken", " — серверу этой версии нужна " + need.label()
                        + ", её на машине нет, взята более новая")
                : "");
        return new Plan(info, choice, install.home(), java, dependencies);
    }

    private static String text(Object value) {
        return value == null ? null : value.toString();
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

    /** The end of what the server said: its console, or its own log when the console is empty. Null - nothing there. */
    private static String consoleTail(Path serverCopy) {
        if (serverCopy == null) {
            return null;
        }
        for (Path log : List.of(serverCopy.resolve("output.log"), serverCopy.resolve("logs").resolve("latest.log"))) {
            try {
                if (!Files.isRegularFile(log)) {
                    continue;
                }
                List<String> lines = new ArrayList<>();
                boolean inAgentEntry = false;
                for (String raw : Files.readAllLines(log, StandardCharsets.ISO_8859_1)) {
                    String line = new String(raw.getBytes(StandardCharsets.ISO_8859_1), StandardCharsets.UTF_8);
                    // The agent prints its event and then the stack of the caller: both are noise here, but the
                    // stack trace of a real exception (it follows a line of the server) stays.
                    inAgentEntry = isAgentNoise(line) || (inAgentEntry && line.stripLeading().startsWith("at "));
                    if (!inAgentEntry && !line.isBlank()) {
                        lines.add(line);
                    }
                }
                if (lines.isEmpty()) {
                    continue;
                }
                String tail = String.join("\n", lines.subList(Math.max(0, lines.size() - CONSOLE_LINES), lines.size()));
                return tail.length() <= CONSOLE_CHARS ? tail : "…" + tail.substring(tail.length() - CONSOLE_CHARS);
            } catch (IOException e) {
                // Try the next log.
            }
        }
        return null;
    }

    /** The lines JarProbe and the JVM add themselves: they say nothing about why the server stopped. */
    private static boolean isAgentNoise(String line) {
        return line.startsWith("[jarprobe]") || line.contains("Sharing is only supported for boot loader classes");
    }

    /** What the report says about the console of a server that did not get ready, even when there is nothing. */
    private static String console(String tail, Integer exitCode) {
        if (tail != null) {
            return tail;
        }
        if (!Lang.russian()) {
            return "(the server console is empty" + (exitCode == null ? "" : ", exit code " + exitCode)
                    + ": the process printed nothing - check that Java starts from the command line)";
        }
        return "(консоль сервера пуста" + (exitCode == null ? "" : ", код выхода " + exitCode)
                + ": процесс ничего не успел вывести - проверьте, что Java запускается из командной строки)";
    }

    /** The server console, its own log, crash reports and the class dumps leave the copy before it is deleted. */
    private static void collect(Path serverCopy, Path workDir) {
        if (serverCopy == null) {
            return;
        }
        try {
            Path log = serverCopy.resolve("output.log");
            if (Files.isRegularFile(log)) {
                Files.copy(log, workDir.resolve("output.log"), StandardCopyOption.REPLACE_EXISTING);
            }
            Path latest = serverCopy.resolve("logs").resolve("latest.log");
            if (Files.isRegularFile(latest)) {
                Files.copy(latest, workDir.resolve("latest.log"), StandardCopyOption.REPLACE_EXISTING);
            }
            Path crashes = serverCopy.resolve("crash-reports");
            if (Files.isDirectory(crashes)) {
                try (Stream<Path> reports = Files.list(crashes)) {
                    for (Path report : reports.filter(Files::isRegularFile).toList()) {
                        Files.copy(report, workDir.resolve(report.getFileName().toString()),
                                StandardCopyOption.REPLACE_EXISTING);
                    }
                }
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
