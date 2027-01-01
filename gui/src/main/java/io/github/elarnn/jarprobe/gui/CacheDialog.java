/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.gui;

import io.github.elarnn.jarprobe.cli.loader.install.DownloadCache;
import io.github.elarnn.jarprobe.core.Lang;
import javafx.concurrent.Task;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.Modality;
import javafx.stage.Stage;
import javafx.stage.Window;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * The downloaded servers, clients and Javas with their sizes; the user ticks what to delete. Nothing is ticked at
 * first. The disk is read and cleaned on a background thread.
 */
final class CacheDialog extends VBox {

    private final DownloadCache cache;
    private final VBox list = new VBox(10);
    private final ScrollPane scroll = new ScrollPane(list);
    private final Label status = Ui.wrapped("", "option-hint");
    private final CheckBox all = new CheckBox(Lang.t("Select all", "Выбрать всё"));
    private final Button delete = Ui.button(Lang.t("Delete", "Удалить"), Icon.TRASH, true);
    private final Button close = Ui.button(Lang.t("Close", "Закрыть"), Icon.X, false);
    private final List<CheckBox> boxes = new ArrayList<>();
    private boolean busy;
    private Runnable onClose = () -> {
    };
    private Runnable onResize = () -> {
    };

    CacheDialog(DownloadCache cache) {
        super(16);
        this.cache = cache;
        getStyleClass().addAll("card", "cache-dialog");
        setPrefWidth(680);
        setMaxWidth(680);
        setMaxHeight(USE_PREF_SIZE);

        scroll.getStyleClass().add("cache-list");
        scroll.setFitToWidth(true);
        scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        scroll.setMaxHeight(340);
        scroll.managedProperty().bind(scroll.visibleProperty());
        scroll.setVisible(false);

        all.setOnAction(e -> {
            // Each box updates "all" in turn, so its state is read once.
            boolean selected = all.isSelected();
            boxes.forEach(box -> box.setSelected(selected));
        });
        delete.setOnAction(e -> work(selected()));
        close.setOnAction(e -> onClose.run());
        HBox buttons = new HBox(12, all, Ui.hSpacer(), close, delete);
        buttons.setAlignment(Pos.CENTER_LEFT);

        getChildren().addAll(Ui.label(Lang.t("Downloaded files", "Скачанные файлы"), "title-lg"),
                Ui.wrapped(Lang.t("JarProbe downloads them again when a check needs them. Files you added to these "
                        + "folders, such as dependencies, are deleted too. Servers you prepared yourself are not "
                        + "listed and stay in place.", "Если для проверки они понадобятся, JarProbe скачает их снова. "
                        + "Вместе с папкой удалятся и файлы, которые вы в неё добавили, например зависимости. "
                        + "Серверы, подготовленные вами вручную, здесь не показаны и останутся на месте."), "option-hint"),
                scroll, status, buttons);
        work(List.of());
    }

    boolean busy() {
        return busy;
    }

    List<CheckBox> boxes() {
        return boxes;
    }

    CheckBox selectAll() {
        return all;
    }

    Button deleteButton() {
        return delete;
    }

    private record Result(List<DownloadCache.Item> items, List<String> failures, long freed) {
    }

    private List<DownloadCache.Item> selected() {
        return boxes.stream().filter(CheckBox::isSelected).map(box -> (DownloadCache.Item) box.getUserData()).toList();
    }

    /** Deletes the given items, if any, and reads the folders anew. */
    private void work(List<DownloadCache.Item> doomed) {
        busy = true;
        list.setDisable(true);
        all.setDisable(true);
        delete.setDisable(true);
        close.setDisable(!doomed.isEmpty());
        status.setText(doomed.isEmpty() ? Lang.t("Reading the folders…", "Читаю папки…") : Lang.t("Deleting…", "Удаляю…"));
        Task<Result> task = new Task<>() {
            @Override
            protected Result call() throws Exception {
                List<String> failures = new ArrayList<>();
                long freed = 0;
                for (DownloadCache.Item item : doomed) {
                    try {
                        cache.delete(item);
                        freed += item.bytes();
                    } catch (IOException e) {
                        failures.add(item.title() + ": " + e.getMessage());
                    }
                }
                return new Result(cache.list(), failures, freed);
            }
        };
        task.setOnSucceeded(e -> {
            Result result = task.getValue();
            show(result.items());
            if (!result.failures().isEmpty()) {
                status.setText(Lang.t("Could not delete:\n", "Не удалось удалить:\n")
                        + String.join("\n", result.failures()));
            } else if (!doomed.isEmpty()) {
                status.setText(Lang.t("Freed: ", "Освобождено: ") + Format.fileSize(result.freed()));
            }
            onResize.run();
        });
        task.setOnFailed(e -> {
            show(List.of());
            status.setText(Lang.t("Could not read the folders: ", "Не удалось прочитать папки: ")
                    + task.getException().getMessage());
            onResize.run();
        });
        Thread thread = new Thread(task, "jarprobe-cache");
        thread.setDaemon(true);
        thread.start();
    }

    private void show(List<DownloadCache.Item> items) {
        busy = false;
        boxes.clear();
        list.getChildren().clear();
        DownloadCache.Kind kind = null;
        for (DownloadCache.Item item : items) {
            if (item.kind() != kind) {
                kind = item.kind();
                list.getChildren().add(Ui.label(title(kind), "card-title"));
            }
            CheckBox box = new CheckBox(item.title());
            box.setUserData(item);
            box.selectedProperty().addListener((obs, old, now) -> selectionChanged());
            boxes.add(box);
            HBox row = new HBox(12, box, Ui.hSpacer(), Ui.label(Format.fileSize(item.bytes()), "option-title"));
            row.setAlignment(Pos.CENTER_LEFT);
            list.getChildren().add(new VBox(4, row, Ui.wrapped(item.dir().toString(), "option-hint")));
        }
        list.setDisable(false);
        scroll.setVisible(!items.isEmpty());
        all.setDisable(items.isEmpty());
        close.setDisable(false);
        status.setText(items.isEmpty() ? Lang.t("Nothing has been downloaded.", "Скачанных файлов нет.")
                : Lang.t("Total: ", "Всего: ") + Format.fileSize(items.stream().mapToLong(DownloadCache.Item::bytes).sum()));
        selectionChanged();
    }

    private void selectionChanged() {
        List<DownloadCache.Item> selected = selected();
        all.setSelected(!boxes.isEmpty() && selected.size() == boxes.size());
        delete.setDisable(selected.isEmpty());
        delete.setText(Lang.t("Delete", "Удалить") + (selected.isEmpty() ? ""
                : " · " + Format.fileSize(selected.stream().mapToLong(DownloadCache.Item::bytes).sum())));
    }

    private static String title(DownloadCache.Kind kind) {
        return switch (kind) {
            case SERVER -> Lang.t("Servers", "Серверы");
            case CLIENT -> Lang.t("Minecraft clients", "Клиенты Minecraft");
            case JAVA -> Lang.t("Java for the servers", "Java для серверов");
            case LEFTOVER -> Lang.t("Unfinished downloads", "Незавершённые загрузки");
        };
    }

    static void show(Window owner, DownloadCache cache) {
        CacheDialog dialog = new CacheDialog(cache);
        StackPane root = new StackPane(dialog);
        root.getStyleClass().add("progress-screen");
        Scene scene = new Scene(root);
        scene.getStylesheets().add(Objects.requireNonNull(
                CacheDialog.class.getResource(JarProbeApp.STYLESHEET)).toExternalForm());
        Stage window = new Stage();
        window.setTitle(Lang.t("Downloaded files", "Скачанные файлы"));
        window.initOwner(owner);
        window.initModality(Modality.APPLICATION_MODAL);
        window.setScene(scene);
        window.setMinWidth(560);
        dialog.onClose = window::close;
        dialog.onResize = window::sizeToScene;
        // A scan must not start while its server is being deleted.
        window.setOnCloseRequest(e -> {
            if (dialog.close.isDisabled()) {
                e.consume();
            }
        });
        window.showAndWait();
    }
}
