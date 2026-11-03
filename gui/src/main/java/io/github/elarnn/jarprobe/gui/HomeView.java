package io.github.elarnn.jarprobe.gui;

import io.github.elarnn.jarprobe.cli.Scan;
import javafx.geometry.Pos;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.text.TextAlignment;

import java.nio.file.Path;
import java.time.Duration;
import java.util.function.Consumer;

/**
 * Start screen: the area for the jar and the scan parameters. A scroll pane, because on a low screen
 * the column does not fit and must scroll instead of being clipped.
 */
final class HomeView extends ScrollPane {

    private static final int[] TIMEOUTS = {10, 20, 60, 120};

    private final ToggleSwitch staticOnly = new ToggleSwitch();
    private final ToggleSwitch hideVm = new ToggleSwitch();
    private final ToggleGroup timeouts = new ToggleGroup();

    HomeView(Consumer<Path> onJar) {
        getStyleClass().add("home");

        Label title = Ui.label("Проверьте jar до установки", "title-xl");
        Label subtitle = Ui.wrapped("Статический анализ байткода и запуск под наблюдением агента: "
                + "что нашлось в коде и что код сделал на самом деле.", "subtitle");
        subtitle.setAlignment(Pos.CENTER);
        subtitle.setTextAlignment(TextAlignment.CENTER);
        VBox hero = new VBox(8, title, subtitle);
        hero.setAlignment(Pos.CENTER);

        VBox column = new VBox(20, hero, new DropZone(onJar), optionsCard(), hideVmCard(), warning());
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

    /** Parameters for Scan - the same as the CLI flags --static-only, --timeout and --hide-vm. */
    Scan.Options options() {
        int seconds = (int) timeouts.getSelectedToggle().getUserData();
        return new Scan.Options(Duration.ofSeconds(seconds), staticOnly.isSelected(), null,
                hideVm.isSelected() && !staticOnly.isSelected());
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
        note.visibleProperty().bind(staticOnly.selectedProperty().not());
        note.managedProperty().bind(note.visibleProperty());
        return note;
    }
}
