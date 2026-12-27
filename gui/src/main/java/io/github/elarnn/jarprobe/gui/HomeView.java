/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.gui;

import io.github.elarnn.jarprobe.cli.Scan;
import io.github.elarnn.jarprobe.cli.SignatureUpdates;
import javafx.application.Platform;
import javafx.scene.control.CheckBox;
import io.github.elarnn.jarprobe.cli.loader.TemplateLibrary;
import io.github.elarnn.jarprobe.core.Lang;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.text.TextAlignment;
import javafx.stage.DirectoryChooser;

import java.io.File;
import java.nio.file.Path;
import java.time.Duration;
import java.util.function.Consumer;

/**
 * Start screen: the area for the jar and the scan parameters. A scroll pane, because on a low screen
 * the column does not fit and must scroll instead of being clipped.
 */
final class HomeView extends ScrollPane {

    private static final int[] TIMEOUTS = {10, 20, 60, 120, 300};

    private final CheckBox modrinth = new CheckBox(Lang.t("Compare SHA-512 with Modrinth","Сверять SHA-512 с Modrinth"));
    private final CheckBox auto = new CheckBox(Lang.t("Check for updates at startup · once daily",
            "Проверять обновления при запуске · раз в сутки"));
    private final Button refresh = Ui.button(Lang.t("Update signatures","Обновить сигнатуры"),Icon.REFRESH,false);
    private final Label status = Ui.wrapped("", "option-hint");
    private final ToggleSwitch staticOnly = new ToggleSwitch();
    private final ToggleSwitch hideVm = new ToggleSwitch();
    private final ToggleGroup timeouts = new ToggleGroup();
    private final ToggleButton isolated = new ToggleButton(Lang.t("Sandbox", "Песочница"));
    private final ToggleButton local = new ToggleButton(Lang.t("Local", "Локально"));
    private final CheckBox consent = new CheckBox(Lang.t("I understand the risks of running locally", "Я понимаю риски локального запуска"));
    private final ToggleGroup modes = new ToggleGroup();
    private final ToggleButton ordinaryMode = new ToggleButton(Lang.t("Static + run", "Статика + динамика"));
    private final ToggleButton serverMode = new ToggleButton(Lang.t("Through the loader server", "Через сервер загрузчика"));
    private final TextField library = new TextField(TemplateLibrary.defaultDir().toString());
    private final TextField template = new TextField();

    HomeView(Consumer<Path> onJar) {
        this(onJar, ignored -> {});
    }

    HomeView(Consumer<Path> onJar, Consumer<java.util.List<Path>> onBatch) {
        getStyleClass().add("home");

        Label title = Ui.label(Lang.t("Check a jar before installing it", "Проверьте jar до установки"), "title-xl");
        Label subtitle = Ui.wrapped(Lang.t("Static analysis of the bytecode and a run watched by an agent: what is "
                + "in the code and what the code really did.", "Статический анализ байткода и запуск под наблюдением "
                + "агента: что нашлось в коде и что код сделал на самом деле."), "subtitle");
        subtitle.setAlignment(Pos.CENTER);
        subtitle.setTextAlignment(TextAlignment.CENTER);
        VBox hero = new VBox(8, title, subtitle);
        hero.setAlignment(Pos.CENTER);

        // The warning stands over the run settings and is said once: it goes away with the run.
        settingsCard = networkCard();
        VBox column = new VBox(12, hero, new DropZone(onJar,onBatch), optionsCard(), environment(), modeCard(), hideVmCard());
        column.setAlignment(Pos.TOP_CENTER);
        column.setMaxWidth(760);
        // Wrapped labels show "..." when the column is squeezed below its preferred height; scroll instead.
        column.setMinHeight(Region.USE_PREF_SIZE);
        column.setMaxHeight(Region.USE_PREF_SIZE);

        StackPane content = new StackPane(column);
        content.getStyleClass().add("home-content");
        setContent(content);
        setFitToWidth(true);
        setFitToHeight(true);
        setHbarPolicy(ScrollBarPolicy.NEVER);
    }

    /**
     * Parameters for Scan - the same as the CLI flags --static-only, --timeout, --hide-vm, --server-templates and
     * --server-template.
     */
    Scan.Options options() {
        int seconds = (int) timeouts.getSelectedToggle().getUserData();
        boolean run = !staticOnly.isSelected();
        return new Scan.Options(Duration.ofSeconds(seconds), staticOnly.isSelected(), null,
                hideVm.isSelected() && run, serverMode.isSelected() && run, folder(template), folder(library)).withModrinth(modrinth.isSelected())
                .withSandbox(run && !local.isSelected());
    }

    private final VBox settingsCard;
    private javafx.stage.Stage settingsWindow;

    void showNetworkSettings() {
        if (settingsWindow == null) {
            var window = new javafx.stage.Stage();
            window.initOwner(getScene().getWindow());
            window.initModality(javafx.stage.Modality.WINDOW_MODAL);
            window.setTitle(Lang.t("Signatures and provenance","Сигнатуры и происхождение"));
            var close = Ui.button(Lang.t("Done","Готово"),Icon.CHECK_CIRCLE,true);
            close.setOnAction(e -> window.close());
            close.setCancelButton(true);
            settingsCard.getChildren().add(new HBox(Ui.hSpacer(),close));
            var root = new StackPane(settingsCard);
            root.getStyleClass().add("progress-screen");
            var scene = new javafx.scene.Scene(root,590,440);
            scene.getStylesheets().addAll(getScene().getStylesheets());
            window.setScene(scene);
            window.setMinWidth(530);
            window.setMinHeight(425);
            settingsWindow = window;
        }
        settingsWindow.show();
    }

    private VBox networkCard() {
        preference(auto,"autoUpdate",System.getProperty("jarprobe.settings")==null);
        preference(modrinth,"modrinth",false);
        var note = Ui.wrapped(Lang.t("Modrinth receives only the file hash. A match confirms publication, not safety.",
                "Modrinth получает только хеш. Совпадение подтверждает публикацию. Проверка угроз продолжается."),"option-hint");
        var card = new VBox(10,Ui.label(Lang.t("Signatures and provenance","Сигнатуры и происхождение"),"option-title"),
                status,refresh,auto,Ui.wrapped(Lang.t("The last successful update remains available offline.",
                "Последняя успешная синхронизация доступна без сети."),"option-hint"),modrinth,note);
        card.getStyleClass().addAll("card","options");
        card.setMaxHeight(Region.USE_PREF_SIZE);
        auto.getStyleClass().add("option-title");
        modrinth.getStyleClass().add("option-title");
        refresh.setOnAction(e -> synchronize(true));
        synchronize(false);
        return card;
    }

    private void preference(CheckBox box,String key,boolean fallback) {
        box.setSelected(Settings.enabled(key,fallback));
        box.setOnAction(e -> {
            try { Settings.save(Settings.file(),key,Boolean.toString(box.isSelected())); }
            catch (java.io.IOException | IllegalArgumentException error) {
                box.setSelected(!box.isSelected());
                status.setText(Lang.t("Could not save setting","Не удалось сохранить настройку"));
            }
        });
    }

    private void synchronize(boolean manual) {
        refresh.setDisable(true);
        boolean update = manual || auto.isSelected() && SignatureUpdates.due();
        status.setText(update ? Lang.t("Checking for updates…","Проверка обновлений…") : Lang.t("Reading signatures…","Чтение базы…"));
        Thread.startVirtualThread(() -> {
            String result;
            try { result = update ? SignatureUpdates.refresh() : SignatureUpdates.status(); }
            catch (Exception ex) {
                String previous;
                try { previous = SignatureUpdates.status(); } catch (Exception ignored) { previous = ""; }
                result = previous + Lang.t(" · Error · "," · Ошибка · ") + ex.getMessage();
            }
            String text = result;
            Platform.runLater(() -> {
                status.setText(text);
                refresh.setDisable(false);
            });
        });
    }

    private static Path folder(TextField field) {
        String text = field.getText().strip();
        return text.isEmpty() ? null : Path.of(text);
    }

    /** Stage 17: the mod runs inside a copy of the user's loader server instead of java -jar. */
    private VBox modeCard() {
        HBox segmented = new HBox(2, ordinaryMode, serverMode);
        segmented.getStyleClass().add("segmented");
        segmented.setMinWidth(Region.USE_PREF_SIZE);
        ordinaryMode.setToggleGroup(modes);
        serverMode.setToggleGroup(modes);
        ordinaryMode.setSelected(true);
        modes.selectedToggleProperty().addListener((obs, old, now) -> {
            if (now == null) {
                old.setSelected(true);
                return;
            }
            // A real server starts for a minute or more: the long timeout comes with the mode, the short one returns.
            int seconds = now == serverMode || isolated.isSelected()
                    ? (int) Scan.DEFAULT_SERVER_TIMEOUT.toSeconds() : (int) Scan.DEFAULT_TIMEOUT.toSeconds();
            timeouts.getToggles().stream()
                    .filter(toggle -> (int) toggle.getUserData() == seconds)
                    .findFirst()
                    .ifPresent(toggle -> toggle.setSelected(true));
        });
        Label title = Ui.label(Lang.t("Run mode", "Режим запуска"), "option-title");
        Region spacer = Ui.hSpacer();
        HBox head = new HBox(14, title, spacer, segmented);
        head.setAlignment(Pos.CENTER_LEFT);

        pathField(library, Lang.t("Template library folder", "Папка библиотеки шаблонов"));
        Button chooseLibrary = Ui.button(Lang.t("Choose a folder", "Выбрать папку"), Icon.FOLDER, false);
        chooseLibrary.setMinWidth(Region.USE_PREF_SIZE);
        chooseLibrary.setOnAction(e -> chooseFolder(library, Lang.t("Server template library", "Библиотека шаблонов серверов")));
        HBox libraryRow = new HBox(10, library, chooseLibrary);
        libraryRow.setAlignment(Pos.CENTER_LEFT);

        pathField(template, Lang.t("Not set - the template is chosen from the library", "Не задан — шаблон выбирается из библиотеки"));
        Button chooseTemplate = Ui.button(Lang.t("Choose a template", "Выбрать шаблон"), Icon.FOLDER, false);
        chooseTemplate.setMinWidth(Region.USE_PREF_SIZE);
        chooseTemplate.setOnAction(e -> chooseFolder(template, Lang.t("Folder of a prepared server", "Папка подготовленного сервера")));
        Button reset = Ui.button(Lang.t("Reset", "Сбросить"), Icon.X, false);
        reset.setMinWidth(Region.USE_PREF_SIZE);
        reset.setOnAction(e -> template.clear());
        reset.disableProperty().bind(template.textProperty().isEmpty());
        HBox templateRow = new HBox(10, template, chooseTemplate, reset);
        templateRow.setAlignment(Pos.CENTER_LEFT);

        Label modsOnly = Ui.wrapped(Lang.t("Minecraft mods only - Fabric, Forge and NeoForge: the mod runs inside a "
                + "real server of its loader.", "Только для модов Minecraft — Fabric, Forge и NeoForge: мод "
                + "запускается внутри настоящего сервера своего загрузчика."), "option-title");
        Label hint = Ui.wrapped(Lang.t("Plugins and ordinary Java programs are not checked this way - for them there "
                + "is the \"Static + run\" mode. The library is a folder with prepared servers in subfolders named "
                + "<loader>-<Minecraft version>-<loader version>, for example fabric-1.20.1-0.15.11. The mod gets "
                + "a compatible template with the fewest missing dependencies, and the Java this Minecraft needs. If none fits, "
                + "JarProbe offers to install a server from the official site - only with your consent. The template "
                + "is not changed and not run - the mod runs in a copy of it, and the copy is deleted after the run. "
                + "The loader of the mod must match the loader of the template.",
                "Плагины и обычные Java-программы так не проверяются — для них режим «Статика + динамика». "
                + "Библиотека — папка с подготовленными серверами в подпапках вида "
                + "<загрузчик>-<версия Minecraft>-<версия загрузчика>, например fabric-1.20.1-0.15.11. Для мода "
                + "берётся совместимый шаблон с наименьшим числом недостающих зависимостей и нужная этому Minecraft Java. "
                + "Если подходящего нет, JarProbe предложит установить сервер с официального сайта — только с "
                + "вашего согласия. Шаблон не меняется и не запускается — мод запускается в его копии, копия "
                + "удаляется после прогона. Загрузчик мода должен совпадать с загрузчиком шаблона."), "option-hint");
        VBox server = new VBox(8, modsOnly, Ui.label(Lang.t("Template library", "Библиотека шаблонов"), "option-hint"), libraryRow,
                Ui.label(Lang.t("A separate template (optional)", "Отдельный шаблон (необязательно)"), "option-hint"), templateRow,
                Ui.wrapped(Lang.t("Place trusted dependency JARs in jarprobe-deps inside the server template. Only required files are added to the copy.",
                        "Положите проверенные JAR зависимостей в jarprobe-deps внутри шаблона сервера. В копию добавятся только необходимые файлы."), "option-hint"),
                drawer(Lang.t("How it works", "Как это работает"), hint));
        server.visibleProperty().bind(serverMode.selectedProperty());
        server.managedProperty().bind(server.visibleProperty());

        VBox card = new VBox(12, head, server);
        card.getStyleClass().addAll("card", "options");
        // Without a run there is no mode to choose.
        card.disableProperty().bind(staticOnly.selectedProperty());
        return card;
    }

    /** A link that opens and closes the explanation under it: closed at first, so the card stays short. */
    private static VBox drawer(String title, Label text) {
        text.setVisible(false);
        text.managedProperty().bind(text.visibleProperty());
        Button toggle = new Button(title, Icon.CHEVRON_RIGHT.node(14));
        toggle.getStyleClass().add("link-button");
        toggle.setOnAction(e -> {
            text.setVisible(!text.isVisible());
            toggle.setGraphic((text.isVisible() ? Icon.CHEVRON_DOWN : Icon.CHEVRON_RIGHT).node(14));
        });
        return new VBox(6, toggle, text);
    }

    private static void pathField(TextField field, String prompt) {
        field.setEditable(false);
        field.setFocusTraversable(false);
        field.setPromptText(prompt);
        field.getStyleClass().add("path-field");
        HBox.setHgrow(field, Priority.ALWAYS);
    }

    private void chooseFolder(TextField field, String title) {
        DirectoryChooser chooser = new DirectoryChooser();
        chooser.setTitle(title);
        String current = field.getText().strip();
        if (!current.isEmpty() && new File(current).isDirectory()) {
            chooser.setInitialDirectory(new File(current));
        }
        File folder = chooser.showDialog(getScene().getWindow());
        if (folder != null) {
            field.setText(folder.getAbsolutePath());
        }
    }

    private HBox optionsCard() {
        Label staticTitle = Ui.label(Lang.t("Static analysis only", "Только статический анализ"), "option-title");
        Label staticHint = Ui.wrapped(Lang.t("the jar is not run", "jar не запускается"), "option-hint");
        VBox staticText = new VBox(2, staticTitle, staticHint);
        staticText.setOnMouseClicked(e -> staticOnly.toggle());
        HBox.setHgrow(staticText, Priority.ALWAYS);
        HBox staticRow = new HBox(14, staticOnly, staticText);
        staticRow.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(staticRow, Priority.ALWAYS);

        HBox segmented = new HBox(2);
        segmented.getStyleClass().add("segmented");
        long defaultSeconds = Scan.DEFAULT_TIMEOUT.toSeconds();
        for (int seconds : TIMEOUTS) {
            ToggleButton button = new ToggleButton(seconds < 60 ? seconds + Lang.t(" s", " с") : seconds / 60 + Lang.t(" min", " мин"));
            button.setUserData(seconds);
            button.setToggleGroup(timeouts);
            button.setSelected(seconds == defaultSeconds);
            segmented.getChildren().add(button);
        }
        // A repeated click on the selected button must not leave the group with no selection.
        timeouts.selectedToggleProperty().addListener((obs, old, now) -> {
            if (now == null) {
                old.setSelected(true);
            }
        });
        Label timeoutTitle = Ui.label(Lang.t("Run timeout", "Таймаут запуска"), "option-hint");
        VBox timeoutBox = new VBox(6, timeoutTitle, segmented);
        timeoutBox.setAlignment(Pos.CENTER_RIGHT);
        // Without this a narrow window squeezes the buttons down to "...".
        timeoutBox.setMinWidth(Region.USE_PREF_SIZE);
        segmented.setMinWidth(Region.USE_PREF_SIZE);
        timeoutBox.disableProperty().bind(staticOnly.selectedProperty());

        HBox card = new HBox(24, staticRow, timeoutBox);
        card.getStyleClass().addAll("card", "options");
        card.setAlignment(Pos.CENTER_LEFT);
        return card;
    }

    private HBox hideVmCard() {
        Label title = Ui.label(Lang.t("Hide the virtual machine", "Скрыть виртуальную машину"), "option-title");
        Label hint = Ui.wrapped(Lang.t("The agent substitutes neutral os.name, java.vm.name and java.vm.vendor so that "
                + "a virtual machine check does not stop the program.", "Агент подставит нейтральные "
                + "os.name, java.vm.name и java.vm.vendor, чтобы проверка виртуалки не остановила программу."),
                "option-hint");
        Label caution = Ui.wrapped(Lang.t("The program may behave differently than on an ordinary machine - the "
                + "report notes it.", "Программа может вести себя не так, как на обычной машине, — это отмечается "
                + "в отчёте."), "option-warning");
        caution.setGraphic(Icon.ALERT.node(16));
        VBox text = new VBox(4, title, hint, caution);
        text.setOnMouseClicked(e -> hideVm.toggle());
        HBox.setHgrow(text, Priority.ALWAYS);

        HBox card = new HBox(14, hideVm, text);
        card.getStyleClass().addAll("card", "options");
        card.setAlignment(Pos.CENTER_LEFT);
        // Without a run there is nothing to hide the machine from.
        card.disableProperty().bind(staticOnly.selectedProperty());
        return card;
    }

    boolean localAllowed() {
        return local.isSelected() && consent.isSelected();
    }

    void requestConsent() {
        setVvalue(1);
        consent.requestFocus();
    }

    private VBox environment() {
        var group = new ToggleGroup();
        isolated.setToggleGroup(group);
        local.setToggleGroup(group);
        isolated.setSelected(true);
        local.setId("local-mode");
        isolated.setId("sandbox-mode");
        consent.setId("local-consent");
        var switches = new HBox(2, isolated, local);
        switches.getStyleClass().add("segmented");
        var row = new HBox(10, Ui.label(Lang.t("Environment", "Окружение"), "card-title"), Ui.hSpacer(), switches);
        row.setAlignment(Pos.CENTER_LEFT);
        var note = Ui.wrapped("", "note-text");
        var warning = new HBox(12, Icon.ALERT.node(20), note);
        warning.getStyleClass().add("note-warning");
        HBox.setHgrow(note, Priority.ALWAYS);
        consent.visibleProperty().bind(local.selectedProperty());
        consent.managedProperty().bind(consent.visibleProperty());
        Runnable update = () -> {
            consent.setSelected(false);
            int seconds = isolated.isSelected() || serverMode.isSelected()
                    ? (int) Scan.DEFAULT_SERVER_TIMEOUT.toSeconds() : (int) Scan.DEFAULT_TIMEOUT.toSeconds();
            timeouts.getToggles().stream().filter(toggle -> (int) toggle.getUserData() == seconds)
                    .findFirst().ifPresent(toggle -> toggle.setSelected(true));
            note.setText(local.isSelected()
                    ? Lang.t("No isolation. The JAR runs with your permissions and can read passwords, change files and access the network. The agent only observes. Use a disposable VM.",
                    "Без изоляции. JAR получит ваши права и сможет читать пароли, менять файлы и выходить в сеть. Агент только наблюдает. Используйте отдельную виртуальную машину.")
                    : Lang.t("Ubuntu / WSL 2 · Linux, no external network. The first run downloads Java 21 and Bubblewrap. Windows-specific behavior may be missed.",
                    "Ubuntu / WSL 2 без внешней сети. При первом запуске загрузятся Java 21 и Bubblewrap. Код для Windows может не сработать."));
            ordinaryMode.setText(local.isSelected() ? Lang.t("Static + run", "Статика + динамика")
                    : Lang.t("Auto", "Автовыбор"));
        };
        group.selectedToggleProperty().addListener((o, old, selected) -> {
            if (selected == null) old.setSelected(true);
            else update.run();
        });
        staticOnly.selectedProperty().addListener((o, old, selected) -> consent.setSelected(false));
        update.run();
        var box = new VBox(10, row, warning, consent);
        box.getStyleClass().add("card");
        box.visibleProperty().bind(staticOnly.selectedProperty().not());
        box.managedProperty().bind(box.visibleProperty());
        return box;
    }
}
