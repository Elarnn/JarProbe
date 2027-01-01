/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli;

import io.github.elarnn.jarprobe.cli.loader.LoaderType;
import io.github.elarnn.jarprobe.cli.loader.ModLoaderDetector;
import io.github.elarnn.jarprobe.cli.loader.ServerMod;
import io.github.elarnn.jarprobe.cli.loader.TemplateLibrary;
import io.github.elarnn.jarprobe.cli.loader.install.ClientInstaller;
import io.github.elarnn.jarprobe.cli.loader.install.InstallPlan;
import io.github.elarnn.jarprobe.cli.loader.install.SandboxFabric;
import io.github.elarnn.jarprobe.cli.loader.install.ServerInstaller;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

import static io.github.elarnn.jarprobe.core.Lang.t;

/**
 * Runs the jars of a folder one after another: each in a client, on a server or with java -jar, whatever suits it.
 * The mods do not see each other, and a jar that failed does not stop the rest. {@link BatchScan} is the same
 * without a run.
 */
public final class RunQueue {

    /** What the user chose: AUTO picks the way for each jar. */
    public enum Mode { AUTO, CLIENT, SERVER }

    public enum Way { CLIENT, SERVER, PROGRAM, STATIC }

    /** @param note why the jar is not run; null - it is */
    public record Item(Path jar, Way way, String note) {
    }

    /** @param unreadable what could not be opened: these rows go into the results as they are */
    public record Plan(List<Item> items, List<BatchScan.Row> unreadable) {
        public long count(Way way) {
            return items.stream().filter(item -> item.way() == way).count();
        }

        /** Minecraft is downloaded and started, so the user has to accept its licence first. */
        public boolean needsMinecraft() {
            return count(Way.CLIENT) + count(Way.SERVER) > 0;
        }
    }

    /** Prepares a client for the mod: the tests replace the real one. */
    interface Clients {
        Path prepare(Path jar, Consumer<String> status) throws IOException, InterruptedException;
    }

    /** From this score on the events and dumps of a local run stay on the disk, as after a single check. */
    private static final int WORTH_KEEPING = 35;

    private final Scan.Options options;
    private final Clients clients;
    private final ServerInstaller servers;

    /** @param options of the window; the licence of Minecraft is already accepted by the user */
    public RunQueue(Scan.Options options) {
        this(options, (jar, status) -> new ClientInstaller(!options.sandbox())
                .prepare(jar, ClientInstaller.cache(!options.sandbox()), true, status), ServerInstaller.official());
    }

    RunQueue(Scan.Options options, Clients clients, ServerInstaller servers) {
        this.options = options;
        this.clients = clients;
        this.servers = servers;
    }

    /** Only reads the jars: nothing is downloaded or run yet. */
    public static Plan plan(List<Path> inputs, Mode mode, boolean sandbox) throws IOException, InterruptedException {
        List<BatchScan.Row> unreadable = new ArrayList<>();
        Collection<Path> jars = BatchScan.collect(inputs, unreadable);
        boolean client = sandbox || ClientInstaller.localSupported();
        List<Item> items = new ArrayList<>();
        for (Path jar : jars) {
            if (Thread.currentThread().isInterrupted()) {
                throw new InterruptedException();
            }
            try {
                items.add(item(jar, mode, client));
            } catch (IOException | RuntimeException e) {
                unreadable.add(new BatchScan.Row(jar.toString(), null, e.toString()));
            }
        }
        return new Plan(List.copyOf(items), List.copyOf(unreadable));
    }

    private static Item item(Path jar, Mode mode, boolean client) throws IOException {
        Optional<LoaderType> loader = ModLoaderDetector.detect(jar);
        if (mode == Mode.CLIENT) {
            return loader.filter(type -> type == LoaderType.FABRIC).isPresent() ? new Item(jar, Way.CLIENT, null)
                    : new Item(jar, Way.STATIC, t("Not run: the client is for Fabric mods only",
                            "Не запускался: клиент поддерживает только моды Fabric"));
        }
        if (loader.isPresent()) {
            if (!ServerMod.clientOnly(jar)) {
                return new Item(jar, Way.SERVER, null);
            }
            return mode == Mode.AUTO && client ? new Item(jar, Way.CLIENT, null)
                    : new Item(jar, Way.STATIC, t("Not run: the mod works only in a client",
                            "Не запускался: мод работает только в клиенте"));
        }
        if (mode == Mode.SERVER) {
            return new Item(jar, Way.STATIC, t("Not run: this is not a Fabric, Forge or NeoForge mod",
                    "Не запускался: это не мод Fabric, Forge или NeoForge"));
        }
        return DynamicRunner.hasMainClass(jar) ? new Item(jar, Way.PROGRAM, null)
                : new Item(jar, Way.STATIC, t("Not run: no Main-Class and no mod loader",
                        "Не запускался: нет Main-Class и загрузчика модов"));
    }

    /** What the queue is doing. */
    public interface Listener {
        /** @param file the jar that has just been started, by its number from zero */
        void started(int index, Path file);

        void step(String text);

        /** A finished jar: a cancelled queue still has these to show. */
        void finished(BatchScan.Row row);
    }

    /** Interrupting the thread stops the jar that is running and the queue with it. */
    public void run(Plan plan, Listener listener) throws InterruptedException {
        plan.unreadable().forEach(listener::finished);
        int index = 0;
        for (Item item : plan.items()) {
            if (Thread.currentThread().isInterrupted()) {
                throw new InterruptedException();
            }
            listener.started(index++, item.jar());
            BatchScan.Row row;
            try {
                row = check(item, listener::step);
            } catch (IOException | RuntimeException e) {
                if (Thread.currentThread().isInterrupted()) {
                    throw new InterruptedException();
                }
                row = new BatchScan.Row(item.jar().toString(), null, e.toString());
            }
            listener.finished(row);
        }
    }

    private BatchScan.Row check(Item item, Consumer<String> step) throws IOException, InterruptedException {
        Path jar = item.jar();
        // Known malware is never run: nothing has to be downloaded for it either.
        if (item.way() == Way.STATIC || Scan.blockedBySignature(jar)) {
            return new BatchScan.Row(jar.toString(), scan(item, statics(), step), item.way() == Way.STATIC ? item.note()
                    : t("Not run: known malware", "Не запускался: известный вредоносный файл"));
        }
        String note = null;
        ScanReport report;
        if (item.way() == Way.CLIENT) {
            Path client;
            try {
                step.accept(t("Checking client", "Проверка клиента"));
                client = clients.prepare(jar, step);
            } catch (IOException e) {
                if (Thread.currentThread().isInterrupted()) {
                    throw new InterruptedException();
                }
                return new BatchScan.Row(jar.toString(), scan(item, statics(), step),
                        t("Not run: ", "Не запускался: ") + e.getMessage());
            }
            report = scan(item, withTimeout(options).withClient(client), step);
        } else if (item.way() == Way.PROGRAM) {
            report = scan(item, options, step);
        } else if (options.sandbox()) {
            InstallPlan install = null;
            try {
                if (options.serverTemplate() == null) {
                    step.accept(t("Looking for a server", "Подбор сервера"));
                    install = new SandboxFabric().plan(jar, options.serverTemplates() == null
                            ? TemplateLibrary.defaultDir() : options.serverTemplates()).orElse(null);
                }
            } catch (IOException e) {
                // The run goes on with the servers that are already there.
                note = t("Could not get the server versions: ", "Не удалось узнать версии сервера: ") + e.getMessage();
            }
            report = Scan.runWithPlan(jar, install == null ? options : options.withInstall(true), install,
                    phase -> step.accept(title(phase, item.way())), step);
        } else {
            report = scan(item, withTimeout(options).withInstall(true), step);
        }
        return new BatchScan.Row(jar.toString(), cleaned(report), note);
    }

    private ScanReport scan(Item item, Scan.Options chosen, Consumer<String> step)
            throws IOException, InterruptedException {
        return Scan.run(item.jar(), chosen, phase -> step.accept(title(phase, item.way())), step, servers);
    }

    private Scan.Options statics() {
        return new Scan.Options(options.timeout(), true, options.workRoot());
    }

    /** The window sets the short timeout of java -jar when the way is chosen for each jar: Minecraft needs longer. */
    private static Scan.Options withTimeout(Scan.Options options) {
        return options.viaServer() || options.sandbox() || options.timeout().compareTo(Scan.DEFAULT_TIMEOUT) != 0
                ? options : options.withTimeout(Scan.DEFAULT_SERVER_TIMEOUT);
    }

    /** A folder of mods would leave gigabytes of run folders: only those worth a look stay. */
    private static ScanReport cleaned(ScanReport report) throws InterruptedException {
        String dir = report.run().workDir();
        if (dir == null || report.unverified() != null || report.assessment().score().points() >= WORTH_KEEPING) {
            return report;
        }
        ServerRunner.deleteTree(Path.of(dir));
        return Files.exists(Path.of(dir)) ? report : report.withoutRunFolder();
    }

    private static String title(Scan.Phase phase, Way way) {
        return switch (phase) {
            case STATIC_ANALYSIS -> t("Static analysis", "Статический анализ");
            case SERVER_INSTALL -> t("Installing a server", "Установка сервера");
            case DYNAMIC_RUN -> way == Way.CLIENT ? t("Client startup", "Запуск клиента")
                    : way == Way.SERVER ? t("Server startup", "Запуск сервера") : t("Running", "Запуск");
            case DUMPS_ANALYSIS, REPORT -> t("Building report", "Подготовка отчёта");
        };
    }
}
