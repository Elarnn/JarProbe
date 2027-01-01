/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.gui;

import io.github.elarnn.jarprobe.cli.HtmlReport;
import io.github.elarnn.jarprobe.cli.BatchScan;
import java.util.List;
import io.github.elarnn.jarprobe.cli.JsonReport;
import io.github.elarnn.jarprobe.cli.RunQueue;
import io.github.elarnn.jarprobe.cli.Scan;
import io.github.elarnn.jarprobe.cli.ScanReport;
import io.github.elarnn.jarprobe.cli.loader.JavaRuntimes;
import io.github.elarnn.jarprobe.cli.loader.ModRequirements;
import io.github.elarnn.jarprobe.cli.loader.TemplateLibrary;
import io.github.elarnn.jarprobe.cli.loader.install.DownloadCache;
import io.github.elarnn.jarprobe.cli.loader.install.InstallPlan;
import io.github.elarnn.jarprobe.cli.loader.install.SandboxFabric;
import io.github.elarnn.jarprobe.cli.loader.install.ServerInstaller;
import io.github.elarnn.jarprobe.core.Lang;
import javafx.animation.FadeTransition;
import javafx.animation.PauseTransition;
import javafx.animation.SequentialTransition;
import javafx.application.Application;
import javafx.concurrent.Task;
import javafx.geometry.Insets;
import javafx.geometry.Rectangle2D;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Screen;
import javafx.stage.Stage;
import javafx.util.Duration;

import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * The JarProbe window. It only displays: scanning is Scan.run from cli, the HTML report is HtmlReport,
 * the same thing the command line calls.
 */
public final class JarProbeApp extends Application {

    static final String STYLESHEET = "/io/github/elarnn/jarprobe/gui/jarprobe.css";

    private static final double PREFERRED_WIDTH = 1120;
    private static final double PREFERRED_HEIGHT = 840;
    private static final double MIN_WIDTH = 860;
    private static final double MIN_HEIGHT = 560;
    /** Room for the title bar and window borders, which are not part of the scene size. */
    private static final double SCREEN_MARGIN = 80;

    private final StackPane content = new StackPane();
    private final StackPane toastLayer = new StackPane();
    private final Overlay overlay = new Overlay();
    // The texts come in relabel(): the saved language is known only in start().
    private final Button clearCache = Ui.button("", Icon.TRASH, false);
    private final Button newScan = Ui.button("", Icon.REFRESH, false);
    private final Button export = Ui.button("", Icon.DOWNLOAD, true);
    private final Button exportJson = Ui.button("", Icon.DOWNLOAD, false);
    private final Label tagline = Ui.label("", "brand-tagline");
    private final ToggleGroup languages = new ToggleGroup();
    private final HBox languageSwitch = new HBox(2);

    private Stage stage;
    private HomeView home;
    private Task<?> running;
    private BatchView batch;
    private Thread runningThread;
    /** The official lists are being asked before the scan; a second click must not start another question. */
    private boolean planning;
    private boolean sandboxConfirmed;
    private boolean clientConfirmed;
    private boolean localClientConfirmed;
    private ScanReport report;
    private Path reportedJar;
    private Scan.Options reportedOptions;
    private File lastExportDirectory;

    @Override
    public void start(Stage primaryStage) {
        Fonts.load();
        Settings.language(Settings.file()).ifPresent(Lang::set);
        stage = primaryStage;
        home = new HomeView(this::startScan,this::startBatch);
        relabel();

        newScan.setOnAction(e -> {
            if (batch == null) showHome();
            else { report = null; show(batch,false); }
        });
        export.setOnAction(e -> exportHtml());
        exportJson.setOnAction(e -> exportJson());
        clearCache.setOnAction(e -> {
            // While a scan is being prepared its server or client may be the one to delete.
            if (!planning) {
                openCache(DownloadCache.of(home.templateLibrary()));
            }
        });
        for (Button button : new Button[] {clearCache, newScan, exportJson, export}) {
            button.setVisible(false);
            button.managedProperty().bind(button.visibleProperty());
        }

        BorderPane screens = new BorderPane();
        screens.setTop(topBar());
        screens.setCenter(new StackPane(content, toastLayer));
        StackPane root = new StackPane(screens, overlay);
        toastLayer.setPickOnBounds(false);
        toastLayer.setMouseTransparent(true);

        Rectangle2D screen = Screen.getPrimary().getVisualBounds();
        Scene scene = new Scene(root, Math.min(PREFERRED_WIDTH, screen.getWidth() - SCREEN_MARGIN),
                Math.min(PREFERRED_HEIGHT, screen.getHeight() - SCREEN_MARGIN));
        scene.getStylesheets().add(Objects.requireNonNull(getClass().getResource(STYLESHEET),
                "no stylesheet " + STYLESHEET).toExternalForm());
        scene.addEventFilter(KeyEvent.ANY, overlay::filterKey);
        stage.setTitle("JarProbe");
        stage.getIcons().addAll(Logo.image(20), Logo.image(40), Logo.image(64), Logo.image(256));
        stage.setMinWidth(Math.min(MIN_WIDTH, screen.getWidth()));
        stage.setMinHeight(Math.min(MIN_HEIGHT, screen.getHeight()));
        stage.setScene(scene);
        showHome();
        stage.show();
        fitToScreen(stage, screen);
    }

    /** The window with its title bar must lie within the visible area of the screen, not stick out below it. */
    static void fitToScreen(Stage window, Rectangle2D screen) {
        if (window.getHeight() > screen.getHeight()) {
            window.setHeight(screen.getHeight());
        }
        if (window.getWidth() > screen.getWidth()) {
            window.setWidth(screen.getWidth());
        }
        window.setX(screen.getMinX() + (screen.getWidth() - window.getWidth()) / 2);
        window.setY(screen.getMinY() + (screen.getHeight() - window.getHeight()) / 2);
    }

    /** Closing the window during a scan: we stop the launched jar rather than leaving it alive. */
    @Override
    public void stop() throws InterruptedException {
        if (running != null) {
            running.cancel(true);
            runningThread.join(10_000);
        }
    }

    void openCache(DownloadCache cache) {
        CachePanel panel = new CachePanel(cache, overlay::close);
        overlay.dropDown(panel, clearCache, panel::closable);
    }

    private Node topBar() {
        Label name = Ui.label("JarProbe", "brand-name");
        VBox brand = new VBox(0, name, tagline);
        HBox bar = new HBox(14, Logo.create(38), brand, Ui.hSpacer(), clearCache, languageSwitch(),
                newScan, exportJson, export);
        bar.getStyleClass().add("topbar");
        bar.setAlignment(Pos.CENTER_LEFT);
        return bar;
    }

    /**
     * EN / RU in the top bar. Only on the home screen: a scan in progress and a report keep the language they were
     * started in, so one screen never mixes two languages.
     */
    private Node languageSwitch() {
        languageSwitch.getStyleClass().add("segmented");
        languageSwitch.setMinWidth(Region.USE_PREF_SIZE);
        languageSwitch.managedProperty().bind(languageSwitch.visibleProperty());
        for (Lang lang : Lang.values()) {
            ToggleButton button = new ToggleButton(lang.code().toUpperCase(Locale.ROOT));
            button.setUserData(lang);
            button.setToggleGroup(languages);
            button.setSelected(lang == Lang.current());
            languageSwitch.getChildren().add(button);
        }
        languages.selectedToggleProperty().addListener((obs, old, now) -> {
            if (now == null) {
                old.setSelected(true);
                return;
            }
            switchLanguage((Lang) now.getUserData());
        });
        return languageSwitch;
    }

    /** The home screen is built anew in the chosen language; the choice is remembered for the next start. */
    void switchLanguage(Lang lang) {
        if (lang == Lang.current()) {
            return;
        }
        Lang.set(lang);
        // Selecting one toggle deselects the other; deselecting first would leave the group empty for a moment,
        // and the listener would put the old language back.
        languages.getToggles().stream()
                .filter(toggle -> toggle.getUserData() == lang)
                .findFirst()
                .ifPresent(toggle -> toggle.setSelected(true));
        home = new HomeView(this::startScan,this::startBatch);
        relabel();
        showHome();
        try {
            Settings.saveLanguage(Settings.file(), lang);
        } catch (IOException e) {
            toast(Icon.ALERT, Lang.t("Could not save the language: ", "Не удалось сохранить язык: ") + e.getMessage(),
                    true);
        }
    }

    private void relabel() {
        newScan.setText(Lang.t("New check", "Новая проверка"));
        export.setText(Lang.t("Export HTML", "Экспорт HTML"));
        exportJson.setText(Lang.t("Export JSON", "Экспорт JSON"));
        clearCache.setText(Lang.t("Clear cache", "Очистить кеш"));
        tagline.setText(Lang.t("a scanner for malicious code in jars", "сканер вредоносного кода в jar"));
    }

    private void show(Node view, boolean reportScreen) {
        content.getChildren().setAll(view);
        languageSwitch.setVisible(view == home);
        clearCache.setVisible(view == home);
        newScan.setVisible(reportScreen);
        export.setVisible(reportScreen);
        exportJson.setVisible(reportScreen);
    }

    private void showHome() {
        batch = null;
        newScan.setText(Lang.t("New check","Новая проверка"));
        report = null;
        show(home, false);
    }

    /** A folder or several jars: without the run a static check, otherwise every jar is started, one after another. */
    void startBatch(List<Path> inputs) {
        if (planning || running != null) return;
        Scan.Options options = home.options();
        if (options.staticOnly()) {
            startStaticBatch(inputs);
            return;
        }
        RunQueue.Mode mode = home.clientSelected() ? RunQueue.Mode.CLIENT
                : options.viaServer() ? RunQueue.Mode.SERVER : RunQueue.Mode.AUTO;
        Task<RunQueue.Plan> task = new Task<>() {
            @Override protected RunQueue.Plan call() throws Exception {
                return RunQueue.plan(inputs, mode, options.sandbox());
            }
        };
        task.setOnSucceeded(e -> {
            planning = false;
            RunQueue.Plan plan = task.getValue();
            if (plan.items().stream().allMatch(item -> item.way() == RunQueue.Way.STATIC)) {
                startQueue(plan, options);
                return;
            }
            Question question = queueQuestion(plan, options);
            overlay.ask(question, () -> {
                if (!question.accepted()) return;
                if (options.sandbox()) sandboxConfirmed = true;
                startQueue(plan, options);
            });
        });
        task.setOnFailed(e -> {
            planning = false;
            showError(inputs.getFirst(), task.getException());
        });
        planning = true;
        Thread thread = new Thread(task, "jarprobe-queue-plan");
        thread.setDaemon(true);
        thread.start();
    }

    private void startStaticBatch(List<Path> inputs) {
        Task<List<BatchScan.Row>> task = new Task<>() {
            @Override protected List<BatchScan.Row> call() throws Exception {
                return BatchScan.run(inputs,(count,total)->{
                    updateProgress(count,total);
                    updateMessage(count+" / "+total);
                });
            }
        };
        task.setOnSucceeded(e -> { finished(); showBatch(task.getValue(),home.options(),false); });
        task.setOnCancelled(e -> { finished(); showHome(); });
        startTask(task,Lang.t("Batch · static only","Пакетная проверка · только статика"),inputs.getFirst());
    }

    private Question queueQuestion(RunQueue.Plan plan, Scan.Options options) {
        long clients = plan.count(RunQueue.Way.CLIENT);
        long programs = plan.count(RunQueue.Way.PROGRAM);
        long statics = plan.count(RunQueue.Way.STATIC);
        var ways = new java.util.StringJoiner(", ");
        if (clients > 0) ways.add(Lang.t("in a client - ", "в клиенте — ") + clients);
        if (plan.count(RunQueue.Way.SERVER) > 0) ways.add(Lang.t("on a server - ", "на сервере — ") + plan.count(RunQueue.Way.SERVER));
        if (programs > 0) ways.add(Lang.t("as a program - ", "как программа — ") + programs);
        if (statics > 0) ways.add(Lang.t("static analysis only - ", "только статика — ") + statics);
        var question = new Question(Lang.t("Run the JAR files one after another?", "Запустить JAR-файлы по очереди?"), overlay::close)
                .point(Icon.LAYERS, Lang.t("JAR files: ", "Файлов: ") + plan.items().size() + ". "
                        + Lang.t("Will run ", "Запуск: ") + ways + ".");
        if (options.sandbox()) {
            question.point(Icon.SHIELD, Lang.t("Each JAR runs separately in Ubuntu / WSL 2 without external network. Java 21 "
                    + "and Bubblewrap are downloaded once.", "Каждый JAR запускается отдельно в Ubuntu / WSL 2, без внешней сети. "
                    + "Java 21 и Bubblewrap загружаются один раз."));
        } else {
            question.point(Icon.ALERT, Lang.t("No isolation: every JAR gets your permissions and the network. Use a "
                    + "disposable virtual machine.", "Без изоляции: каждый JAR получит ваши права и доступ в сеть. Используйте "
                    + "отдельную виртуальную машину.")
                    + (clients == 0 ? "" : Lang.t(" For the client small game windows open and close by themselves.",
                            " Для клиента будут открываться небольшие окна игры и сами закрываться.")));
        }
        if (!plan.needsMinecraft()) {
            return question.cancel().accept(Lang.t("Run", "Запустить"), Icon.PLAY);
        }
        return question
                .point(Icon.DOWNLOAD, Lang.t("JarProbe downloads the missing Minecraft, loaders and Java from the official "
                        + "servers. A mod takes about a minute, longer with a download.", "JarProbe загрузит недостающие Minecraft, "
                        + "загрузчики и Java с официальных серверов. Один мод занимает около минуты, с загрузкой дольше.")
                        + (options.sandbox() ? Lang.t(" Forge and NeoForge need a prepared server.",
                                " Для Forge и NeoForge нужен готовый сервер.") : ""))
                .point(Icon.FILE_TEXT, Lang.t("For licensed Minecraft Java users. You accept the Minecraft EULA.",
                        "Для владельцев Minecraft Java. Вы принимаете EULA Minecraft."))
                .link(Lang.t("Open the text of the Minecraft licence", "Открыть текст лицензии Minecraft"),
                        () -> getHostServices().showDocument("https://aka.ms/MinecraftEULA"))
                .cancel()
                .accept(Lang.t("I accept the EULA", "Принимаю EULA"), Icon.CHECK_CIRCLE);
    }

    private void startQueue(RunQueue.Plan plan, Scan.Options options) {
        var task = new QueueTask(plan, options);
        task.setOnSucceeded(e -> { finished(); showBatch(task.getValue(),options,true); });
        // What is already checked is not lost.
        task.setOnCancelled(e -> {
            finished();
            if (task.finishedRows().isEmpty()) showHome();
            else showBatch(task.finishedRows(),options,true);
        });
        startTask(task,Lang.t("Checking one after another","Проверка по очереди"),plan.items().isEmpty()
                ? Path.of(plan.unreadable().getFirst().file()) : plan.items().getFirst().jar());
    }

    private void startClient(Path jar, Scan.Options options) {
        if (running != null) return;
        boolean local = !options.sandbox();
        if (local ? !localClientConfirmed : !clientConfirmed) {
            Question question = (local ? localClientQuestion() : sandboxClientQuestion())
                    .point(Icon.FILE_TEXT, Lang.t("For licensed Minecraft Java users. You accept the Minecraft EULA "
                            + "for this session.", "Для владельцев Minecraft Java. Вы принимаете EULA Minecraft на этот сеанс."))
                    .link(Lang.t("Open the text of the Minecraft licence", "Открыть текст лицензии Minecraft"),
                            () -> getHostServices().showDocument("https://aka.ms/MinecraftEULA"))
                    .cancel()
                    .accept(Lang.t("I accept the EULA", "Принимаю EULA"), Icon.CHECK_CIRCLE);
            overlay.ask(question, () -> {
                if (question.accepted()) {
                    if (local) localClientConfirmed = true;
                    else clientConfirmed = true;
                    startClient(jar, options);
                }
            });
            return;
        }
        // The client is prepared for any jar here: for one that is not a Fabric mod it says so itself.
        var task = new QueueTask(new RunQueue.Plan(List.of(new RunQueue.Item(jar, RunQueue.Way.CLIENT, null)), List.of()), options);
        task.setOnSucceeded(e -> {
            finished();
            BatchScan.Row row = task.getValue().getFirst();
            if (row.report()!=null && row.error()==null) showReport(row.report(),jar,options);
            else showBatch(task.getValue(),options,true);
        });
        task.setOnCancelled(e -> { finished(); showHome(); });
        startTask(task,local ? Lang.t("Client · Fabric", "Клиент · Fabric")
                : Lang.t("Background client · Fabric", "Фоновый клиент · Fabric"),jar);
    }

    /** The screen of a long check of several files: what is being done, a bar and the cancel. */
    private void startTask(Task<?> task, String title, Path first) {
        var bar = new javafx.scene.control.ProgressBar();
        bar.setMaxWidth(Double.MAX_VALUE);
        bar.progressProperty().bind(task.progressProperty());
        var status = Ui.wrapped("","option-title");
        status.textProperty().bind(task.messageProperty());
        var cancel = Ui.button(Lang.t("Cancel","Отмена"),Icon.X,false);
        cancel.setOnAction(e -> task.cancel(true));
        var panel = new VBox(16,Ui.label(title,"title-lg"),status,bar,cancel);
        panel.getStyleClass().add("card");
        panel.setMaxSize(680,Region.USE_PREF_SIZE);
        task.setOnFailed(e -> { finished(); showError(first,task.getException()); });
        running = task;
        runningThread = new Thread(task,"jarprobe-batch");
        runningThread.setDaemon(true);
        show(new StackPane(panel),false);
        runningThread.start();
    }

    private void showBatch(List<BatchScan.Row> rows, Scan.Options options, boolean runs) {
        batch = new BatchView(rows,row -> {
            newScan.setText(Lang.t("To results","К списку"));
            // The queue has already tried to install a server: the report does not offer it once more.
            showReport(row.report(),Path.of(row.file()),row.report().run().server()==null ? options : options.withInstall(true));
        },this::showHome,runs);
        show(batch,false);
    }

    private Question sandboxClientQuestion() {
        return new Question(Lang.t("Run in a background client?", "Запустить в фоновом клиенте?"), overlay::close)
                .point(Icon.DOWNLOAD, Lang.t("JarProbe downloads the client, Fabric, Java and Xvfb it needs.",
                        "JarProbe загрузит нужные версии клиента, Fabric, Java и Xvfb."))
                .point(Icon.SHIELD, Lang.t("The JAR runs in Ubuntu / WSL 2 without a game window, account "
                        + "data or external network.", "JAR запускается в Ubuntu / WSL 2, без окна игры, данных аккаунта и "
                        + "внешней сети."));
    }

    private Question localClientQuestion() {
        return new Question(Lang.t("Run in a client on this computer?", "Запустить в клиенте на этом компьютере?"), overlay::close)
                .point(Icon.ALERT, Lang.t("No isolation: the mod gets your permissions and the network. Use a disposable "
                        + "virtual machine.", "Без изоляции: мод получит ваши права и доступ в сеть. Используйте отдельную "
                        + "виртуальную машину."))
                .point(Icon.DOWNLOAD, Lang.t("JarProbe downloads the client and Fabric, and Java 21 if it is missing.",
                        "JarProbe загрузит нужные версии клиента и Fabric, а также Java 21, если её нет."))
                .point(Icon.PLAY, Lang.t("A small game window opens and closes by itself. In a virtual machine turn on "
                        + "3D acceleration.", "Откроется небольшое окно игры и само закроется. В виртуальной машине включите "
                        + "3D-ускорение."));
    }

    void startScan(Path jar) {
        if (planning || running != null) return;
        Scan.Options options = home.options();
        if (home.clientSelected()) {
            startClient(jar,options);
            return;
        }
        if (options.sandbox() && !sandboxConfirmed) {
            Question question = new Question(Lang.t("Prepare and check the sandbox?", "Подготовить и проверить песочницу?"),
                    overlay::close)
                    .point(Icon.TERMINAL, Lang.t("Requires Ubuntu x64 with systemd. On Windows it runs in WSL 2.",
                            "Нужна Ubuntu x64 с systemd. На Windows она работает в WSL 2."))
                    .point(Icon.DOWNLOAD, Lang.t("Java 21 and Bubblewrap are downloaded once from Adoptium and Ubuntu "
                            + "and verified by SHA-256.", "JarProbe один раз загрузит Java 21 и Bubblewrap с серверов Adoptium и "
                            + "Ubuntu и сверит SHA-256."))
                    .point(Icon.LAYERS, Lang.t("For Fabric mods JarProbe asks separately before downloading a server. "
                            + "Forge and NeoForge need a prepared one.", "Для модов Fabric JarProbe отдельно спросит, скачать ли сервер. "
                            + "Для Forge и NeoForge нужен готовый."))
                    .point(Icon.SHIELD, Lang.t("If the sandbox does not start, the jar is not run locally instead.",
                            "Если песочница не запустится, jar не будет запущен локально вместо неё."))
                    .cancel()
                    .accept(Lang.t("Continue", "Продолжить"), Icon.PLAY);
            overlay.ask(question, () -> {
                if (question.accepted()) {
                    sandboxConfirmed = true;
                    startScan(jar);
                }
            });
            return;
        }
        if (wantsServerInstall(options)) {
            // Stage 17c: ask about the missing server BEFORE the scan, not after it - a scan without the server run is useless.
            offerInstall(jar, options);
        } else {
            startScan(jar, options);
        }
    }

    private void startScan(Path jar, Scan.Options options) {
        startScan(jar, options, null);
    }

    private void startScan(Path jar, Scan.Options options, InstallPlan approved) {
        ScanTask task = new ScanTask(jar, options, approved);
        ProgressView progress = new ProgressView(jar, options, () -> task.cancel(true));
        task.phaseProperty().addListener((obs, old, phase) -> progress.setPhase(phase));
        // What is happening inside a long step: the download and the official installer of a server.
        task.messageProperty().addListener((obs, old, detail) -> progress.setDetail(detail));
        task.setOnSucceeded(e -> {
            progress.stop();
            finished();
            showReport(task.getValue(), jar, options);
        });
        task.setOnFailed(e -> {
            progress.stop();
            finished();
            showError(jar, task.getException());
        });
        task.setOnCancelled(e -> {
            progress.stop();
            finished();
            showHome();
        });

        running = task;
        runningThread = new Thread(task, "jarprobe-scan");
        runningThread.setDaemon(true);
        show(progress, false);
        runningThread.start();
    }

    private static String message(Throwable error) {
        return error.getMessage() == null || error.getMessage().isBlank()
                ? error.getClass().getSimpleName()
                : error.getMessage();
    }

    private void finished() {
        running = null;
        runningThread = null;
    }

    private void showReport(ScanReport scanReport, Path jar, Scan.Options options) {
        report = scanReport;
        reportedJar = jar;
        reportedOptions = options;
        Runnable install = canInstall(scanReport, options) ? () -> installServer(jar, options) : null;
        show(new ReportView(scanReport, url -> getHostServices().showDocument(url), install), true);
    }

    /**
     * Stage 17c: the run through the server did not happen for want of a fitting template - then JarProbe can
     * install one. Not offered for a template the user pointed at themselves, and not offered twice.
     */
    private static boolean canInstall(ScanReport report, Scan.Options options) {
        ScanReport.ServerMode server = report.run().server();
        return server != null && server.fellBack() && server.officialSite() != null
                && options.serverTemplate() == null && !options.installServer();
    }

    /** The scan goes through the server of the loader, with a library of the user's own and nothing allowed yet. */
    private static boolean wantsServerInstall(Scan.Options options) {
        return (options.sandbox() || options.viaServer()) && !options.staticOnly() && options.serverTemplate() == null
                && !options.installServer();
    }

    /**
     * Before the scan: if the library has no server for this mod, asks the official lists what can be installed and
     * shows what would be downloaded. The user accepts the Minecraft EULA - the scan runs with the install; the user
     * declines (or nothing can be installed) - the scan runs as before, and the report still offers the install.
     * Nothing is downloaded before the user agrees.
     */
    private void offerInstall(Path jar, Scan.Options options) {
        if (planning) {
            return;
        }
        var client = new java.util.concurrent.atomic.AtomicBoolean();
        Task<InstallPlan> task = new Task<>() {
            @Override
            protected InstallPlan call() throws Exception {
                if (options.sandbox() && !options.viaServer()
                        && io.github.elarnn.jarprobe.cli.loader.ServerMod.clientOnly(jar)
                        && !Scan.blockedBySignature(jar)) {
                    client.set(true);
                    return null;
                }
                return missingServerPlan(jar, options);
            }
        };
        task.setOnSucceeded(e -> {
            planning = false;
            if (client.get()) {
                startClient(jar,options);
                return;
            }
            InstallPlan plan = task.getValue();
            if (plan == null) {
                startScan(jar, options);
                return;
            }
            askInstall(plan, install -> startScan(jar, install ? options.withInstall(true) : options,
                    install && options.sandbox() ? plan : null));
        });
        task.setOnFailed(e -> {
            planning = false;
            String why = Lang.t("Could not get the server versions: ", "Не удалось узнать версии сервера: ")
                    + message(task.getException());
            if (options.sandbox()) {
                Question warning = new Question(Lang.t("Could not prepare a server", "Не удалось подготовить сервер"),
                        overlay::close)
                        .point(Icon.ALERT, why)
                        .point(Icon.INFO, Lang.t("The check continues with the files that are already here.",
                                "Проверка продолжится с имеющимися файлами."))
                        .accept(Lang.t("Continue", "Продолжить"), Icon.PLAY);
                overlay.ask(warning, () -> startScan(jar, options));
            } else {
                toast(Icon.ALERT, why, true);
                startScan(jar, options);
            }
        });
        planning = true;
        toast(Icon.GLOBE, Lang.t("Checking whether the library has a server for this mod…", "Проверяю, есть ли в библиотеке сервер под этот мод…"), false);
        Thread thread = new Thread(task, "jarprobe-install-plan");
        thread.setDaemon(true);
        thread.start();
    }

    private void askInstall(InstallPlan plan, Consumer<Boolean> answer) {
        InstallDialog dialog = new InstallDialog(plan, url -> getHostServices().showDocument(url), overlay::close);
        overlay.ask(dialog, () -> answer.accept(dialog.confirmed()));
    }

    /** The plan of an install, or null when there is nothing to install: the library already has a fitting server. */
    private static InstallPlan missingServerPlan(Path jar, Scan.Options options) throws IOException, InterruptedException {
        if (options.sandbox()) {
            if (Scan.blockedBySignature(jar)) return null;
            Path root = options.serverTemplates() == null ? TemplateLibrary.defaultDir() : options.serverTemplates();
            return new SandboxFabric().plan(jar, root).orElse(null);
        }
        Optional<ModRequirements> read = ModRequirements.read(jar);
        if (read.isEmpty()) {
            return null;
        }
        ModRequirements mod = read.get();
        Path library = options.serverTemplates() == null ? TemplateLibrary.defaultDir() : options.serverTemplates();
        if (TemplateLibrary.choose(library, TemplateLibrary.list(library), mod).isPresent()) {
            return null;
        }
        return ServerInstaller.official().plan(mod, library, JavaRuntimes.discover()).orElse(null);
    }

    /**
     * From the report: the same as before the scan, but the user asked for it themselves, so a missing plan is told.
     */
    private void installServer(Path jar, Scan.Options options) {
        Task<InstallPlan> task = new Task<>() {
            @Override
            protected InstallPlan call() throws Exception {
                InstallPlan plan = missingServerPlan(jar, options);
                if (plan == null) {
                    throw new IOException(Lang.t("the official version lists have no server for the requirements "
                            + "of the mod and the Java of this machine", "в официальных списках версий нет сервера под "
                            + "требования мода и Java этой машины"));
                }
                return plan;
            }
        };
        task.setOnSucceeded(e -> {
            // The user may have left the report, or asked twice, while the lists were loading.
            if (report == null || !jar.equals(reportedJar) || overlay.isOpen()) {
                return;
            }
            askInstall(task.getValue(), install -> {
                if (install) {
                    startScan(jar, options.withInstall(true));
                }
            });
        });
        task.setOnFailed(e -> toast(Icon.ALERT,
                Lang.t("Could not get the server versions: ", "Не удалось узнать версии сервера: ")
                        + message(task.getException()), true));
        toast(Icon.GLOBE, Lang.t("Looking at the official version lists of the loader…", "Смотрю официальные списки версий загрузчика…"), false);
        Thread thread = new Thread(task, "jarprobe-install-plan");
        thread.setDaemon(true);
        thread.start();
    }

    private void showError(Path jar, Throwable error) {
        String message = message(error);
        Button back = Ui.button(Lang.t("Choose another file", "Выбрать другой файл"), Icon.FOLDER, true);
        back.setOnAction(e -> showHome());

        VBox card = new VBox(16,
                Ui.iconTile(Icon.SHIELD_X, 64, 32, "error-icon"),
                Ui.label(Lang.t("Could not check the file", "Не удалось проверить файл"), "title-lg"),
                Ui.label(jar.getFileName()==null ? jar.toString() : jar.getFileName().toString(), "file-name"),
                Ui.wrapped(message, "error-text"),
                back);
        card.getStyleClass().addAll("card", "error-card");
        card.setAlignment(Pos.CENTER);
        card.setMaxWidth(560);
        card.setMaxHeight(Region.USE_PREF_SIZE);
        show(new StackPane(card), false);
    }

    private void exportHtml() {
        export(Lang.t("Save the HTML report", "Сохранить HTML-отчёт"), "-report.html",
                Lang.t("HTML report (*.html)", "HTML-отчёт (*.html)"), "*.html", HtmlReport::write);
    }

    private void exportJson() {
        export(Lang.t("Save the JSON report", "Сохранить JSON-отчёт"), "-report.json",
                Lang.t("JSON report (*.json)", "JSON-отчёт (*.json)"), "*.json", JsonReport::write);
    }

    private interface ReportWriter {
        void write(ScanReport report, Path file) throws IOException;
    }

    private void export(String dialogTitle, String suffix, String filterName, String pattern, ReportWriter writer) {
        if (report == null) {
            return;
        }
        String base = reportedJar.getFileName().toString().replaceFirst("(?i)\\.jar$", "");
        FileChooser chooser = new FileChooser();
        chooser.setTitle(dialogTitle);
        chooser.setInitialFileName(base + suffix);
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter(filterName, pattern));
        if (lastExportDirectory != null && lastExportDirectory.isDirectory()) {
            chooser.setInitialDirectory(lastExportDirectory);
        }
        File file = chooser.showSaveDialog(stage);
        if (file == null) {
            return;
        }
        lastExportDirectory = file.getParentFile();
        try {
            writer.write(report, file.toPath());
            toast(Icon.CHECK_CIRCLE, Lang.t("Report saved: ", "Отчёт сохранён: ") + file.getAbsolutePath(), false);
        } catch (IOException e) {
            toast(Icon.ALERT, Lang.t("Could not save the report: ", "Не удалось сохранить отчёт: ") + e.getMessage(), true);
        }
    }

    /** A pop-up message at the bottom of the window: appears, stays a few seconds and fades. */
    private void toast(Icon icon, String text, boolean error) {
        Label label = Ui.label(text, "toast-text");
        label.setGraphic(icon.node(18));
        HBox toast = new HBox(label);
        toast.getStyleClass().addAll("toast", error ? "toast-error" : "toast-ok");
        toast.setMaxSize(Region.USE_PREF_SIZE, Region.USE_PREF_SIZE);
        StackPane.setAlignment(toast, Pos.BOTTOM_CENTER);
        StackPane.setMargin(toast, new Insets(0, 0, 28, 0));

        toastLayer.getChildren().setAll(toast);
        FadeTransition in = new FadeTransition(Duration.millis(180), toast);
        in.setFromValue(0);
        in.setToValue(1);
        FadeTransition out = new FadeTransition(Duration.millis(400), toast);
        out.setToValue(0);
        SequentialTransition sequence = new SequentialTransition(in, new PauseTransition(Duration.seconds(4)), out);
        sequence.setOnFinished(e -> toastLayer.getChildren().remove(toast));
        sequence.play();
    }
}
