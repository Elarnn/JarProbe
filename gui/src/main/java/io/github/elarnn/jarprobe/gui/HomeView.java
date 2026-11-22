package io.github.elarnn.jarprobe.gui;

import io.github.elarnn.jarprobe.cli.Scan;
import io.github.elarnn.jarprobe.cli.VirtualBoxSandbox;
import io.github.elarnn.jarprobe.cli.loader.TemplateLibrary;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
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

    private final ToggleSwitch staticOnly = new ToggleSwitch();
    private final ToggleSwitch hideVm = new ToggleSwitch();
    private final ToggleGroup timeouts = new ToggleGroup();
    private final ToggleGroup modes = new ToggleGroup();
    private final ToggleButton ordinaryMode = new ToggleButton("Статика + динамика");
    private final ToggleButton serverMode = new ToggleButton("Сервер загрузчика");
    private final ToggleButton dockerMode = new ToggleButton("Docker");
    private final ToggleButton virtualBoxMode = new ToggleButton("VirtualBox");
    private final TextField library = new TextField(TemplateLibrary.defaultDir().toString());
    private final TextField template = new TextField();
    private final TextField vboxVm = new TextField();
    private final TextField vboxSnapshot = new TextField();
    private final TextField vboxUser = new TextField();
    private final PasswordField vboxPassword = new PasswordField();

    HomeView(Consumer<Path> onJar) {
        getStyleClass().add("home");

        Label title = Ui.label("Проверьте jar до установки", "title-xl");
        Label subtitle = Ui.wrapped("Статический анализ байткода и запуск под наблюдением агента: "
                + "что нашлось в коде и что код сделал на самом деле.", "subtitle");
        subtitle.setAlignment(Pos.CENTER);
        subtitle.setTextAlignment(TextAlignment.CENTER);
        VBox hero = new VBox(8, title, subtitle);
        hero.setAlignment(Pos.CENTER);

        VBox column = new VBox(20, hero, new DropZone(onJar), optionsCard(), modeCard(), hideVmCard(),
                warning());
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
     * --server-template, --sandbox docker, --sandbox virtualbox. With VirtualBox the machine must be filled in:
     * see {@link #virtualBoxMissing()}.
     */
    Scan.Options options() {
        int seconds = (int) timeouts.getSelectedToggle().getUserData();
        boolean run = !staticOnly.isSelected();
        if (run && dockerMode.isSelected()) {
            // The download of the image is asked for separately, right before the scan.
            return Scan.Options.docker(Duration.ofSeconds(seconds), null, hideVm.isSelected(), false);
        }
        if (run && virtualBoxMode.isSelected()) {
            return Scan.Options.virtualBox(Duration.ofSeconds(seconds), null, hideVm.isSelected(),
                    new VirtualBoxSandbox.Machine(vboxVm.getText(), vboxSnapshot.getText(), vboxUser.getText(),
                            vboxPassword.getText()));
        }
        return new Scan.Options(Duration.ofSeconds(seconds), staticOnly.isSelected(), null,
                hideVm.isSelected() && run, serverMode.isSelected() && run, folder(template), folder(library));
    }

    /** What the VirtualBox mode still lacks before a scan, in words; null - nothing (or another mode). */
    String virtualBoxMissing() {
        if (staticOnly.isSelected() || !virtualBoxMode.isSelected()) {
            return null;
        }
        if (vboxVm.getText().isBlank()) {
            return "Укажите машину VirtualBox, в клоне которой запускать jar";
        }
        if (vboxUser.getText().isBlank()) {
            return "Укажите пользователя гостя VirtualBox";
        }
        if (vboxPassword.getText().contains("\n") || vboxPassword.getText().contains("\r")) {
            return "Пароль гостя не может содержать перевод строки";
        }
        return null;
    }

    private static Path folder(TextField field) {
        String text = field.getText().strip();
        return text.isEmpty() ? null : Path.of(text);
    }

    /** Stage 17: the mod runs inside a copy of the user's loader server instead of java -jar. */
    private VBox modeCard() {
        HBox segmented = new HBox(2, ordinaryMode, serverMode, dockerMode, virtualBoxMode);
        segmented.getStyleClass().add("segmented");
        segmented.setMinWidth(Region.USE_PREF_SIZE);
        segmented.setMaxWidth(Region.USE_PREF_SIZE);
        ordinaryMode.setToggleGroup(modes);
        serverMode.setToggleGroup(modes);
        dockerMode.setToggleGroup(modes);
        virtualBoxMode.setToggleGroup(modes);
        ordinaryMode.setSelected(true);
        modes.selectedToggleProperty().addListener((obs, old, now) -> {
            if (now == null) {
                old.setSelected(true);
                return;
            }
            // A real server starts for a minute or more: the long timeout comes with the mode, the short one returns.
            int seconds = now == serverMode
                    ? (int) Scan.DEFAULT_SERVER_TIMEOUT.toSeconds() : (int) Scan.DEFAULT_TIMEOUT.toSeconds();
            timeouts.getToggles().stream()
                    .filter(toggle -> (int) toggle.getUserData() == seconds)
                    .findFirst()
                    .ifPresent(toggle -> toggle.setSelected(true));
        });
        Label title = Ui.label("Режим запуска", "option-title");
        // The modes do not fit next to the title in a narrow window: they go under it.
        VBox head = new VBox(8, title, segmented);
        head.setAlignment(Pos.CENTER_LEFT);

        pathField(library, "Папка библиотеки шаблонов");
        Button chooseLibrary = Ui.button("Выбрать папку", Icon.FOLDER, false);
        chooseLibrary.setMinWidth(Region.USE_PREF_SIZE);
        chooseLibrary.setOnAction(e -> chooseFolder(library, "Библиотека шаблонов серверов"));
        HBox libraryRow = new HBox(10, library, chooseLibrary);
        libraryRow.setAlignment(Pos.CENTER_LEFT);

        pathField(template, "Не задан — шаблон выбирается из библиотеки");
        Button chooseTemplate = Ui.button("Выбрать шаблон", Icon.FOLDER, false);
        chooseTemplate.setMinWidth(Region.USE_PREF_SIZE);
        chooseTemplate.setOnAction(e -> chooseFolder(template, "Папка подготовленного сервера"));
        Button reset = Ui.button("Сбросить", Icon.X, false);
        reset.setMinWidth(Region.USE_PREF_SIZE);
        reset.setOnAction(e -> template.clear());
        reset.disableProperty().bind(template.textProperty().isEmpty());
        HBox templateRow = new HBox(10, template, chooseTemplate, reset);
        templateRow.setAlignment(Pos.CENTER_LEFT);

        Label hint = Ui.wrapped("Библиотека — папка с подготовленными серверами в подпапках вида "
                + "<загрузчик>-<версия Minecraft>-<версия загрузчика>, например fabric-1.20.1-0.15.11. Для мода "
                + "берётся самый новый шаблон, подходящий по его требованиям, и нужная этому Minecraft Java. "
                + "JarProbe ничего не скачивает: сервер готовят официальным установщиком и принимают в нём EULA "
                + "(eula=true). Шаблон не меняется и не запускается — мод запускается в его копии, копия удаляется "
                + "после прогона. Загрузчик мода должен совпадать с загрузчиком шаблона.", "option-hint");
        Label caution = Ui.wrapped("Код мода реально выполнится на этой машине с правами пользователя: "
                + "делайте такие проверки в виртуальной машине.", "option-warning");
        caution.setGraphic(Icon.ALERT.node(16));
        VBox server = new VBox(8, Ui.label("Библиотека шаблонов", "option-hint"), libraryRow,
                Ui.label("Отдельный шаблон (необязательно)", "option-hint"), templateRow, hint, caution);
        server.visibleProperty().bind(serverMode.selectedProperty());
        server.managedProperty().bind(server.visibleProperty());

        Label dockerHint = Ui.wrapped("Jar запускается не на этой машине, а в контейнере Docker из "
                + "официального образа eclipse-temurin:21-jre: без сети, система только для чтения, без привилегий, "
                + "от непривилегированного пользователя, с лимитами памяти и процессов. В домашней папке контейнера "
                + "лежат фейковые данные Discord, браузеров и лаунчера — попытки их прочитать видны в отчёте. "
                + "Docker должен быть установлен и запущен; если его нет, jar не запускается вовсе. Образ "
                + "скачивается только с вашего согласия.", "option-hint");
        Label dockerCaution = Ui.wrapped("Контейнер использует ядро этой машины — изоляция сильная, но не "
                + "абсолютная. Внутри Linux: поведение, рассчитанное только на Windows, может не проявиться.",
                "option-warning");
        dockerCaution.setGraphic(Icon.ALERT.node(16));
        VBox docker = new VBox(8, dockerHint, dockerCaution);
        docker.visibleProperty().bind(dockerMode.selectedProperty());
        docker.managedProperty().bind(docker.visibleProperty());

        VBox card = new VBox(12, head, server, docker, virtualBoxPane());
        card.getStyleClass().addAll("card", "options");
        // Without a run there is no mode to choose.
        card.disableProperty().bind(staticOnly.selectedProperty());
        return card;
    }

    /** Stage 19: a throwaway clone of the user's VirtualBox machine. */
    private VBox virtualBoxPane() {
        inputField(vboxVm, "Имя или UUID машины");
        inputField(vboxSnapshot, "Не задан — текущий снимок машины");
        inputField(vboxUser, "Пользователь гостя");
        inputField(vboxPassword, "Пароль (может быть пустым)");
        HBox machineRow = new HBox(10, labelled("Машина", vboxVm), labelled("Снимок (необязательно)", vboxSnapshot));
        HBox userRow = new HBox(10, labelled("Пользователь", vboxUser), labelled("Пароль", vboxPassword));

        Label hint = Ui.wrapped("Jar запускается не на этой машине, а в одноразовом связанном клоне снимка вашей "
                + "машины VirtualBox: у клона отключены все сетевые адаптеры, общие папки, буфер обмена, "
                + "перетаскивание, USB и порты, это перепроверяется до запуска; клон работает без окна и удаляется "
                + "после прогона, ваша машина и снимок не меняются. Нужен VirtualBox 7 и машина с Guest Additions, "
                + "Java 17+ в системном PATH, пользователем и снимком чистого состояния. JarProbe ничего не "
                + "скачивает; если VirtualBox или машина недоступны, jar не запускается вовсе. Пароль не попадает "
                + "ни в командную строку, ни в отчёт.", "option-hint");
        Label caution = Ui.wrapped("Не держите в этой машине настоящих учётных записей и данных. Машина VirtualBox "
                + "узнаваема изнутри — код, проверяющий окружение, может затаиться. Если JarProbe сам работает в "
                + "виртуальной машине, для VirtualBox нужна вложенная виртуализация.", "option-warning");
        caution.setGraphic(Icon.ALERT.node(16));
        VBox pane = new VBox(8, machineRow, userRow, hint, caution);
        pane.visibleProperty().bind(virtualBoxMode.selectedProperty());
        pane.managedProperty().bind(pane.visibleProperty());
        return pane;
    }

    private static VBox labelled(String title, TextField field) {
        VBox box = new VBox(4, Ui.label(title, "option-hint"), field);
        HBox.setHgrow(box, Priority.ALWAYS);
        // Equal halves in both rows, whatever the prompt texts.
        box.setPrefWidth(0);
        box.setMaxWidth(Double.MAX_VALUE);
        return box;
    }

    private static void inputField(TextField field, String prompt) {
        field.setPromptText(prompt);
        field.getStyleClass().add("path-field");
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
        Label staticTitle = Ui.label("Только статический анализ", "option-title");
        Label staticHint = Ui.wrapped("jar не запускается — безопасный режим для подозрительных файлов", "option-hint");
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
            ToggleButton button = new ToggleButton(seconds < 60 ? seconds + " с" : seconds / 60 + " мин");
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
        Label timeoutTitle = Ui.label("Таймаут запуска", "option-hint");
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
        Label title = Ui.label("Скрыть виртуальную машину", "option-title");
        Label hint = Ui.wrapped("Агент подставит нейтральные os.name, java.vm.name и java.vm.vendor, чтобы проверка "
                + "виртуалки не остановила программу. По умолчанию выключено.", "option-hint");
        Label caution = Ui.wrapped("Опция меняет наблюдаемое окружение: программа может вести себя не так, как на обычной "
                + "машине. Включение будет отмечено в отчёте.", "option-warning");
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

    private HBox warning() {
        Label text = Ui.wrapped("Динамический анализ запускает jar на этом компьютере. Агент только наблюдает "
                + "и ничего не блокирует — подозрительные файлы проверяйте в виртуальной машине "
                + "или в режиме «Только статический анализ».", "note-text");
        HBox.setHgrow(text, Priority.ALWAYS);
        HBox note = new HBox(12, Icon.ALERT.node(20), text);
        note.getStyleClass().add("note-warning");
        note.setAlignment(Pos.CENTER_LEFT);
        // In a sandbox the jar does not run on this machine.
        note.visibleProperty().bind(staticOnly.selectedProperty().not().and(dockerMode.selectedProperty().not())
                .and(virtualBoxMode.selectedProperty().not()));
        note.managedProperty().bind(note.visibleProperty());
        return note;
    }
}
