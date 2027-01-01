/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli.loader.install;

import io.github.elarnn.jarprobe.cli.loader.JavaRuntimes;
import io.github.elarnn.jarprobe.cli.loader.LoaderType;
import io.github.elarnn.jarprobe.cli.loader.ModRequirements;
import io.github.elarnn.jarprobe.cli.loader.ServerTemplate;
import io.github.elarnn.jarprobe.cli.loader.TemplateLibrary;
import io.github.elarnn.jarprobe.cli.loader.Version;
import io.github.elarnn.jarprobe.core.Lang;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.LongConsumer;

/**
 * Installs a server template by itself (stage 17c), when the library has nothing that fits the mod. This is the
 * single exception to the rule "JarProbe downloads nothing", and it holds only here and only after the user agreed:
 * {@link #install} refuses to do anything until the Minecraft EULA is accepted by them.
 *
 * What happens: the official installer of the loader is downloaded from a hardcoded official host over https
 * (see {@link Sources}), its published sha1 is checked, and then it is started - the installer itself downloads
 * Minecraft and the libraries, as it does for any player. That is foreign code running with the user's privileges,
 * so nothing but the official addresses is ever used and the installer jar is deleted afterwards: JarProbe keeps
 * and redistributes nobody else's files, the server jar of Minecraft stays in the user's own library.
 *
 * Until the install is finished the server lies in a hidden folder next to the library: a partial install - after
 * an error or a cancelled scan - is deleted, so a broken template never reaches the library.
 */
public final class ServerInstaller {

    /** The console of the installer stays in the template: with it a failed install can be understood. */
    public static final String LOG = "install.log";

    /** The installers download hundreds of megabytes; a slow line still finishes within this. */
    private static final Duration TIMEOUT = Duration.ofMinutes(30);
    private static final Duration POLL = Duration.ofMillis(300);
    private static final String INSTALLER_JAR = "jarprobe-loader-installer.jar";
    /** Together with POLL that is three seconds of waiting for a file someone else still holds. */
    private static final int DELETE_ATTEMPTS = 10;

    private final Sources sources;
    private final Downloads downloads;
    private final ServerCatalog catalog;
    private final JavaInstaller javaInstaller;
    private final Path javaDir;

    /** The real one: the official lists and hosts. */
    public static ServerInstaller official() {
        return new ServerInstaller(Sources.OFFICIAL);
    }

    /** @param sources only {@link Sources#OFFICIAL} in work; the tests pass a fake source on localhost */
    public ServerInstaller(Sources sources) {
        this(sources, JavaRuntimes.managedDir());
    }

    /** @param javaDir where a Java that has to be downloaded is unpacked; the tests pass a folder of their own */
    public ServerInstaller(Sources sources, Path javaDir) {
        this.sources = sources;
        this.downloads = new Downloads(sources);
        this.catalog = new ServerCatalog(sources, downloads);
        this.javaInstaller = new JavaInstaller(sources);
        this.javaDir = javaDir;
    }

    /**
     * The closest stable server that fits the mod and can run on this machine. Only the version lists are read;
     * nothing is downloaded or installed yet.
     *
     * @param library  the library of templates; null - ~/.jarprobe/servers
     * @param runtimes the Javas of this machine: a version without a suitable Java is not offered
     * @return empty - the official lists have nothing that fits the mod and this machine
     */
    public Optional<InstallPlan> plan(ModRequirements mod, Path library, JavaRuntimes runtimes)
            throws IOException, InterruptedException {
        Path dir = library == null ? TemplateLibrary.defaultDir() : library;
        Map<Integer, JavaDownload> offered = new HashMap<>();
        List<ServerCatalog.Option> options = new ArrayList<>(catalog.options(mod.loader()));
        options.sort(Comparator.comparing(ServerCatalog.Option::minecraft, mod.closest()));
        for (ServerCatalog.Option option : options) {
            if (!mod.minecraft().allows(option.minecraft())) {
                continue;
            }
            Optional<JavaRuntimes.Need> need = JavaRuntimes.needWithAgent(option.minecraft());
            if (need.isEmpty()) {
                // Minecraft that old runs on Java 8/11, where the agent cannot be loaded.
                continue;
            }
            Optional<JavaRuntimes.Install> java = runtimes.pick(need.get(), mod.java().range());
            Path javaHome;
            int javaMajor;
            JavaDownload download = null;
            if (java.isPresent()) {
                javaHome = java.get().home();
                javaMajor = java.get().major();
            } else {
                // No Java of this machine fits: the official build of Temurin is offered instead.
                download = downloadable(need.get(), mod, offered);
                if (download == null) {
                    continue;
                }
                javaHome = download.target();
                javaMajor = download.major();
            }
            for (Version loaderVersion : option.loaderVersions()) {
                if (!mod.loaderVersion().allows(loaderVersion)) {
                    continue;
                }
                URI installer = catalog.installer(mod.loader(), option.minecraft(), loaderVersion);
                long size;
                try {
                    size = downloads.size(installer);
                } catch (Downloads.Missing e) {
                    // This version has no published installer: the next one is tried.
                    continue;
                }
                return Optional.of(new InstallPlan(mod.loader(), option.minecraft(), loaderVersion, installer, size,
                        dir, javaHome, javaMajor, sources.minecraftEula(), download));
            }
        }
        return Optional.empty();
    }

    /** Where the Javas that were downloaded live: {@code JavaRuntimes.discover(javaDir())} finds them. */
    public Path javaDir() {
        return javaDir;
    }

    /**
     * Downloads a Java for a server whose template is already there but whose Java is not. The user agreed to the
     * install beforehand (the flags or the dialog), the rules are the same as for the server itself.
     *
     * @return the home of the Java; empty - the official source has no build that fits this machine and the mod
     */
    public Optional<Path> installJava(JavaRuntimes.Need need, ModRequirements mod, Consumer<String> progress)
            throws IOException, InterruptedException {
        JavaDownload download = downloadable(need, mod, new HashMap<>());
        if (download == null) {
            return Optional.empty();
        }
        if (JavaInstaller.installed(download)) {
            return Optional.of(JavaInstaller.home(download.target()));
        }
        return Optional.of(javaInstaller.install(download, progress));
    }

    /**
     * The Temurin build to download for this need: the version the server was made for first. Each major version is
     * asked of the Adoptium API once per plan.
     *
     * @param offered what the API already said in this plan: major version to the answer (null - no build)
     * @return null - nothing to download, or no source of Java builds
     */
    private JavaDownload downloadable(JavaRuntimes.Need need, ModRequirements mod, Map<Integer, JavaDownload> offered)
            throws IOException, InterruptedException {
        for (int major : JavaRuntimes.downloadable(need, mod.java().range())) {
            if (!offered.containsKey(major)) {
                offered.put(major, javaInstaller.plan(major, javaDir).orElse(null));
            }
            if (offered.get(major) != null) {
                return offered.get(major);
            }
        }
        return null;
    }

    /**
     * Downloads the official installer and installs the server into the library.
     *
     * @param minecraftEulaAccepted the user accepted the Minecraft EULA themselves; false - nothing is downloaded
     * @param progress              what is happening now, for the window and the console
     * @return the installed template, as the library sees it
     */
    public ServerTemplate.Info install(InstallPlan plan, boolean minecraftEulaAccepted, Consumer<String> progress)
            throws IOException, InterruptedException {
        if (!minecraftEulaAccepted) {
            throw new IllegalStateException(Lang.t("The Minecraft licence (EULA, " + plan.eula() + ") is not "
                    + "accepted: JarProbe downloads nothing and creates no eula.txt without the user's consent",
                    "Лицензия Minecraft (EULA, " + plan.eula() + ") не принята: "
                    + "JarProbe ничего не скачивает и не создаёт eula.txt без согласия пользователя"));
        }
        Path target = plan.target();
        if (Files.exists(target)) {
            throw new IOException(Lang.t("The folder " + target.toAbsolutePath() + " already exists: delete it or "
                    + "choose another template library", "Папка " + target.toAbsolutePath() + " уже есть: удалите "
                    + "её или выберите другую библиотеку шаблонов"));
        }
        Path javaHome = plan.javaHome();
        if (plan.javaDownload() != null) {
            javaHome = JavaInstaller.installed(plan.javaDownload())
                    ? JavaInstaller.home(plan.javaDownload().target())
                    : javaInstaller.install(plan.javaDownload(), progress);
        }
        Files.createDirectories(plan.library());
        // Until it is ready the server lies aside: only a finished template gets the name the library looks for.
        Path temp = plan.library().resolve(".jarprobe-install-" + plan.folderName());
        deleteTree(temp);
        Files.createDirectories(temp);
        try {
            Path installer = temp.resolve(INSTALLER_JAR);
            progress.accept(Lang.t("Downloading the installer of ", "Скачиваю установщик ") + plan.loader().title()
                    + " (" + plan.size() + Lang.t(") from ", ") с ") + plan.host());
            String sha1 = downloads.download(plan.installer(), installer, percent(plan, progress));
            downloads.verify(plan.installer(), sha1, downloads.publishedSha1(plan.installer()));
            progress.accept(Lang.t("Running the official installer " + plan.title()
                    + ": it downloads Minecraft and the libraries", "Запускаю официальный установщик " + plan.title()
                    + ": он скачает Minecraft и библиотеки"));
            run(plan, javaHome, temp, installer, progress);
            // Someone else's installer is not kept and not copied into the runs. Right after it has run the
            // system may still hold the jar it was started from, so the deletion is a patient one.
            deleteTree(installer);
            ServerTemplate.describe(temp).orElseThrow(() -> new IOException(Lang.t("The installer " + plan.title()
                    + " finished, but there is no prepared server in " + temp.toAbsolutePath() + ": see " + LOG,
                    "Установщик " + plan.title() + " закончил работу, но подготовленного сервера в "
                    + temp.toAbsolutePath() + " нет: смотрите " + LOG)));
            if (plan.loader() == LoaderType.FABRIC) {
                // Most Fabric mods need it. The run takes it only for the mods that do.
                new SandboxFabric(sources, URI.create(sources.fabricMaven())).fabricApi(plan, temp, progress);
            }
            acceptEula(temp, plan);
            progress.accept(Lang.t("The server is ready, moving it into the template library: ",
                    "Сервер готов, переношу в библиотеку шаблонов: ") + target.toAbsolutePath());
            move(temp, target);
        } catch (IOException | InterruptedException | RuntimeException e) {
            try {
                deleteTree(temp);
            } catch (IOException failed) {
                // What could not be deleted is said after the real reason, not instead of it.
                e.addSuppressed(failed);
            }
            throw e;
        }
        return ServerTemplate.describe(target).orElseThrow(() -> new IOException(Lang.t("The installed server "
                + target.toAbsolutePath() + " is not recognized as a template", "Установленный сервер "
                + target.toAbsolutePath() + " не распознан как шаблон")));
    }

    /** Runs the official installer and waits for it, telling what its console says. */
    private static void run(InstallPlan plan, Path javaHome, Path dir, Path installer, Consumer<String> progress)
            throws IOException, InterruptedException {
        List<String> command = new ArrayList<>(List.of(
                JavaRuntimes.executable(javaHome).toString(), "-Djava.awt.headless=true",
                "-jar", installer.toAbsolutePath().toString()));
        if (plan.loader() == LoaderType.FABRIC) {
            command.addAll(List.of("server", "-dir", dir.toAbsolutePath().toString(),
                    "-mcversion", plan.minecraft().toString(), "-loader", plan.loaderVersion().toString(),
                    "-downloadMinecraft"));
        } else {
            command.addAll(List.of("--installServer", dir.toAbsolutePath().toString()));
        }
        Path log = dir.resolve(LOG);
        Process process = new ProcessBuilder(command)
                .directory(dir.toFile())
                .redirectErrorStream(true)
                .redirectOutput(log.toFile())
                .start();
        long deadline = System.nanoTime() + TIMEOUT.toNanos();
        String said = "";
        try {
            while (!process.waitFor(POLL.toMillis(), TimeUnit.MILLISECONDS)) {
                if (System.nanoTime() >= deadline) {
                    throw new IOException(Lang.t("The installer " + plan.title() + " did not finish in "
                            + TIMEOUT.toMinutes() + " minutes: the install is cancelled", "Установщик " + plan.title()
                            + " не закончил за " + TIMEOUT.toMinutes() + " минут: установка отменена"));
                }
                String line = lastLine(log);
                if (!line.isEmpty() && !line.equals(said)) {
                    said = line;
                    progress.accept(Lang.t("Installer: ", "Установщик: ") + line);
                }
            }
        } finally {
            // An error, a timeout or a cancelled scan: the installer must not stay alive.
            if (process.isAlive()) {
                process.destroyForcibly();
            }
        }
        if (process.exitValue() != 0) {
            throw new IOException(Lang.t("The installer " + plan.title() + " exited with code ",
                    "Установщик " + plan.title() + " завершился с кодом ") + process.exitValue()
                    + (said.isEmpty() ? "" : " (" + said + ")"));
        }
    }

    /** eula.txt appears only here - after the user accepted the licence themselves. */
    static void acceptEula(Path dir, InstallPlan plan) throws IOException {
        Files.writeString(dir.resolve("eula.txt"), String.join(System.lineSeparator(),
                "# Minecraft licence (EULA): " + plan.eula(),
                "# The JarProbe user accepted it themselves in the server install dialog.",
                "eula=true", ""), StandardCharsets.UTF_8);
    }

    /** Reports the download in whole percents: byte by byte would be hundreds of lines a second. */
    private static LongConsumer percent(InstallPlan plan, Consumer<String> progress) {
        long total = plan.installerBytes();
        long[] said = {-1};
        return bytes -> {
            long done = total > 0 ? bytes * 100 / total : bytes / (1024 * 1024);
            if (done != said[0]) {
                said[0] = done;
                progress.accept(total > 0
                        ? Lang.t("Downloading the installer of ", "Скачиваю установщик ") + plan.loader().title()
                        + ": " + done + "%"
                        : Lang.t("Downloading the installer of ", "Скачиваю установщик ") + plan.loader().title()
                        + ": " + done + Lang.t(" MB", " МБ"));
            }
        };
    }

    /** The last non-blank line of the growing log: only the tail is read, the installers write a lot. */
    private static String lastLine(Path log) {
        try (RandomAccessFile file = new RandomAccessFile(log.toFile(), "r")) {
            long length = file.length();
            int size = (int) Math.min(length, 4096);
            byte[] bytes = new byte[size];
            file.seek(length - size);
            file.readFully(bytes);
            String[] lines = new String(bytes, StandardCharsets.ISO_8859_1).split("\\R");
            for (int i = lines.length - 1; i >= 0; i--) {
                String line = lines[i].strip();
                if (!line.isEmpty()) {
                    return line.length() > 120 ? line.substring(0, 120) + "..." : line;
                }
            }
        } catch (IOException e) {
            // The log is not there yet or is being written: nothing to tell this time.
        }
        return "";
    }

    private static void move(Path temp, Path target) throws IOException {
        try {
            Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            // Another file system or a folder held by an antivirus: an ordinary move still works.
            Files.move(temp, target);
        }
    }

    /**
     * Deletes a file or a whole folder, waiting for it. On Windows a file that was just written or just run - the
     * downloaded installer, the console of the installer - is held for a moment by the system or an antivirus, so
     * the deletion is retried: a broken template must not stay in the library because of that.
     */
    static void deleteTree(Path dir) throws IOException {
        IOException held = null;
        for (int attempt = 0; attempt < DELETE_ATTEMPTS; attempt++) {
            if (!Files.exists(dir)) {
                return;
            }
            try {
                delete(dir);
                return;
            } catch (IOException e) {
                held = e;
            }
            try {
                Thread.sleep(POLL.toMillis());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        if (held != null) {
            throw held;
        }
    }

    /** Whether JarProbe installed this server: {@link #acceptEula} names it in eula.txt, in every language. */
    static boolean installed(Path dir) throws IOException {
        Path eula = dir.resolve("eula.txt");
        return Files.isRegularFile(eula)
                && Files.readString(eula, StandardCharsets.ISO_8859_1).contains("JarProbe");
    }

    /**
     * The paths are collected before anything is deleted: an open walk of its own holds the folder on Windows.
     * A junction counts as a folder there; it is removed itself and never entered, its target is someone else's.
     */
    private static void delete(Path dir) throws IOException {
        List<Path> paths = new ArrayList<>();
        Files.walkFileTree(dir, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path path, BasicFileAttributes attrs) {
                paths.add(path);
                return attrs.isOther() ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path path, BasicFileAttributes attrs) {
                paths.add(path);
                return FileVisitResult.CONTINUE;
            }
        });
        for (Path path : paths.reversed()) {
            Files.deleteIfExists(path);
        }
    }
}
