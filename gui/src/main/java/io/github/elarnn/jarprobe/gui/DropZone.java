/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.gui;

import io.github.elarnn.jarprobe.core.Lang;

import javafx.css.PseudoClass;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.input.DragEvent;
import javafx.scene.input.TransferMode;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;

import java.io.File;
import java.nio.file.Path;
import java.util.Optional;
import java.util.function.Consumer;

/** The area jars are dragged onto; a click or the button opens an ordinary file chooser. */
final class DropZone extends VBox {

    private static final PseudoClass DRAG_OVER = PseudoClass.getPseudoClass("drag-over");
    private static final PseudoClass DRAG_REJECT = PseudoClass.getPseudoClass("drag-reject");

    /** Folder of the last choice - so the next dialog opens in the same place. */
    private static File lastDirectory;

    private final Consumer<Path> onJar;
    private final Label title;

    DropZone(Consumer<Path> onJar) {
        this.onJar = onJar;
        getStyleClass().add("drop-zone");
        setAlignment(Pos.CENTER);

        StackPane icon = Ui.iconTile(Icon.UPLOAD, 84, 38, "drop-icon");
        title = Ui.label(dropTitle(), "drop-title");
        Label hint = Ui.label(Lang.t("Fabric, Forge and NeoForge mods, plugins and ordinary Java applications", "Моды Fabric, Forge и NeoForge, плагины и обычные Java-приложения"), "drop-hint");
        Label or = Ui.label(Lang.t("or", "или"), "drop-or");
        Button choose = Ui.button(Lang.t("Choose a file", "Выбрать файл"), Icon.FOLDER, true);
        choose.setOnAction(e -> choose());

        getChildren().addAll(icon, title, hint, or, choose);
        setOnMouseClicked(e -> choose());
        setOnDragEntered(this::dragEntered);
        setOnDragOver(this::dragOver);
        setOnDragExited(e -> resetDrag());
        setOnDragDropped(this::dropped);
    }

    private void dragEntered(DragEvent e) {
        boolean jar = JarFiles.pick(e.getDragboard().getFiles()).isPresent();
        pseudoClassStateChanged(DRAG_OVER, jar);
        pseudoClassStateChanged(DRAG_REJECT, !jar);
        title.setText(jar ? Lang.t("Release to start the check", "Отпустите, чтобы начать проверку")
                : Lang.t("A file with the .jar extension is needed", "Нужен файл с расширением .jar"));
        e.consume();
    }

    private void dragOver(DragEvent e) {
        if (JarFiles.pick(e.getDragboard().getFiles()).isPresent()) {
            e.acceptTransferModes(TransferMode.COPY);
        }
        e.consume();
    }

    private void dropped(DragEvent e) {
        Optional<Path> jar = JarFiles.pick(e.getDragboard().getFiles());
        resetDrag();
        e.setDropCompleted(jar.isPresent());
        e.consume();
        jar.ifPresent(onJar);
    }

    private void resetDrag() {
        pseudoClassStateChanged(DRAG_OVER, false);
        pseudoClassStateChanged(DRAG_REJECT, false);
        title.setText(dropTitle());
    }

    private void choose() {
        FileChooser chooser = new FileChooser();
        chooser.setTitle(Lang.t("Choose a jar to check", "Выберите jar для проверки"));
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter(Lang.t("Jar files (*.jar)", "Jar-файлы (*.jar)"), "*.jar"));
        if (lastDirectory != null && lastDirectory.isDirectory()) {
            chooser.setInitialDirectory(lastDirectory);
        }
        File file = chooser.showOpenDialog(getScene().getWindow());
        if (file != null) {
            lastDirectory = file.getParentFile();
            onJar.accept(file.toPath());
        }
    }

    private static String dropTitle() {
        return Lang.t("Drop a jar file here", "Перетащите jar-файл сюда");
    }
}
