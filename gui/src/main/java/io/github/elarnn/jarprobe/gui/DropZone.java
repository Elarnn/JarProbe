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
import java.util.List;
import java.util.function.Consumer;

/** The area jars are dragged onto; a click or the button opens an ordinary file chooser. */
final class DropZone extends VBox {

    private static final PseudoClass DRAG_OVER = PseudoClass.getPseudoClass("drag-over");
    private static final PseudoClass DRAG_REJECT = PseudoClass.getPseudoClass("drag-reject");

    /** Folder of the last choice - so the next dialog opens in the same place. */
    private static File lastDirectory;

    private final Consumer<Path> onJar;
    private final Consumer<List<Path>> onBatch;
    private final Label title;

    DropZone(Consumer<Path> onJar, Consumer<List<Path>> onBatch) {
        this.onBatch = onBatch;
        this.onJar = onJar;
        getStyleClass().add("drop-zone");
        setAlignment(Pos.CENTER);

        StackPane icon = Ui.iconTile(Icon.UPLOAD, 64, 32, "drop-icon");
        title = Ui.label(dropTitle(), "drop-title");
        Label hint = Ui.label(Lang.t("Fabric, Forge and NeoForge mods, plugins and ordinary Java applications", "Моды Fabric, Forge и NeoForge, плагины и обычные Java-приложения"), "drop-hint");
        Label or = Ui.label(Lang.t("or", "или"), "drop-or");
        Button choose = Ui.button(Lang.t("Choose a file", "Выбрать файл"), Icon.FOLDER, true);
        choose.setOnAction(e -> choose());

        Button folder = Ui.button(Lang.t("Folder · static only","Папка · только статика"), Icon.LAYERS, false);
        folder.setOnAction(e -> {
            var picker = new javafx.stage.DirectoryChooser();
            picker.setTitle(Lang.t("Scan folder","Проверить папку"));
            if (lastDirectory!=null && lastDirectory.isDirectory()) picker.setInitialDirectory(lastDirectory);
            File dir = picker.showDialog(getScene().getWindow());
            if (dir!=null) {
                lastDirectory = dir;
                onBatch.accept(List.of(dir.toPath()));
            }
        });
        var buttons = new javafx.scene.layout.HBox(12,choose,folder);
        buttons.setAlignment(Pos.CENTER);
        getChildren().addAll(icon, title, hint, or, buttons);
        setOnMouseClicked(e -> {
            for (var node = e.getPickResult().getIntersectedNode(); node != null; node = node.getParent())
                if (node instanceof Button) return;
            choose();
        });
        setOnDragEntered(this::dragEntered);
        setOnDragOver(this::dragOver);
        setOnDragExited(e -> resetDrag());
        setOnDragDropped(this::dropped);
    }

    private void dragEntered(DragEvent e) {
        boolean jar = !JarFiles.inputs(e.getDragboard().getFiles()).isEmpty();
        pseudoClassStateChanged(DRAG_OVER, jar);
        pseudoClassStateChanged(DRAG_REJECT, !jar);
        title.setText(jar ? Lang.t("Release to start the check", "Отпустите, чтобы начать проверку")
                : Lang.t("Choose a folder or JAR", "Выберите папку или JAR"));
        e.consume();
    }

    private void dragOver(DragEvent e) {
        if (!JarFiles.inputs(e.getDragboard().getFiles()).isEmpty()) {
            e.acceptTransferModes(TransferMode.COPY);
        }
        e.consume();
    }

    private void dropped(DragEvent e) {
        var files = e.getDragboard().getFiles();
        var paths = JarFiles.inputs(files);
        boolean multiple = files.size()>1;
        resetDrag();
        e.setDropCompleted(!paths.isEmpty());
        e.consume();
        if (!paths.isEmpty()) {
            if (multiple) onBatch.accept(paths);
            else accept(paths);
        }
    }

    private void accept(List<Path> paths) {
        if (paths.size()==1 && java.nio.file.Files.isRegularFile(paths.getFirst(),java.nio.file.LinkOption.NOFOLLOW_LINKS)
                && paths.getFirst().toString().toLowerCase(java.util.Locale.ROOT).endsWith(".jar")) onJar.accept(paths.getFirst());
        else onBatch.accept(paths);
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
        var files = chooser.showOpenMultipleDialog(getScene().getWindow());
        if (files != null && !files.isEmpty()) {
            lastDirectory = files.getFirst().getParentFile();
            accept(files.stream().map(File::toPath).toList());
        }
    }

    private static String dropTitle() {
        return Lang.t("Drop JAR files or a folder", "Перетащите JAR-файлы или папку");
    }
}
