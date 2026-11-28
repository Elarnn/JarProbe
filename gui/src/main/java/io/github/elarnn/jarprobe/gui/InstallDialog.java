/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.gui;

import io.github.elarnn.jarprobe.cli.loader.install.InstallPlan;
import io.github.elarnn.jarprobe.core.Lang;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.Modality;
import javafx.stage.Stage;
import javafx.stage.Window;

import java.util.Objects;
import java.util.function.Consumer;

/**
 * The consent dialog before an automatic server install (stage 17c): what will be downloaded, from where and how
 * much of it, where it will be put - and the Minecraft EULA with a switch to accept it.
 *
 * Nothing is downloaded while this is on the screen: the install button stays disabled until the user accepts the
 * licence themselves, and eula.txt appears only afterwards.
 */
final class InstallDialog extends VBox {

    private final ToggleSwitch accepted = new ToggleSwitch();
    private final Button install = Ui.button(Lang.t("Install the server", "Установить сервер"), Icon.DOWNLOAD, true);
    private final Button cancel = Ui.button(Lang.t("Cancel", "Отмена"), Icon.X, false);
    private boolean confirmed;
    private Runnable onClose = () -> {
    };

    /** @param openLink opens the text of the EULA in the system browser */
    InstallDialog(InstallPlan plan, Consumer<String> openLink) {
        super(16);
        getStyleClass().addAll("card", "install-dialog");
        setMaxWidth(680);
        setMaxHeight(USE_PREF_SIZE);

        getChildren().add(Ui.wrapped(Lang.t("Install the server ", "Установить сервер ") + plan.title() + "?", "title-lg"));
        getChildren().add(Ui.wrapped(Lang.t("The library has no fitting template. JarProbe can install the server "
                + "itself - the only case when it downloads anything, and only with your consent.",
                "Подходящего шаблона в библиотеке нет. JarProbe может установить сервер сам — "
                + "это единственный случай, когда он что-то скачивает, и только с вашего согласия."), "option-hint"));
        VBox lines = new VBox(6);
        for (String line : plan.lines()) {
            lines.getChildren().add(Ui.wrapped(line, "step-detail"));
        }
        getChildren().add(lines);

        Button eula = Ui.button(Lang.t("Open the text of the Minecraft licence", "Открыть текст лицензии Minecraft"), Icon.LINK, false);
        eula.getStyleClass().setAll("link-button");
        eula.setOnAction(e -> openLink.accept(plan.eula().toString()));
        getChildren().add(eula);

        Label text = Ui.wrapped(Lang.t("I accept the Minecraft licence (EULA). While the switch is off, JarProbe "
                + "downloads nothing and creates no eula.txt.", "Я принимаю лицензию Minecraft (EULA). Пока "
                + "переключатель выключен, JarProbe ничего не скачивает и не создаёт eula.txt."), "option-warning");
        text.setGraphic(Icon.ALERT.node(16));
        text.setOnMouseClicked(e -> accepted.toggle());
        HBox.setHgrow(text, Priority.ALWAYS);
        HBox consent = new HBox(14, accepted, text);
        consent.setAlignment(Pos.CENTER_LEFT);
        getChildren().add(consent);

        install.disableProperty().bind(accepted.selectedProperty().not());
        install.setOnAction(e -> {
            confirmed = accepted.isSelected();
            onClose.run();
        });
        cancel.setOnAction(e -> onClose.run());
        HBox buttons = new HBox(12, Ui.hSpacer(), cancel, install);
        buttons.setAlignment(Pos.CENTER_RIGHT);
        getChildren().add(buttons);
    }

    /** The user accepted the licence and asked for the install. */
    boolean confirmed() {
        return confirmed;
    }

    ToggleSwitch consent() {
        return accepted;
    }

    Button installButton() {
        return install;
    }

    /** Shows the dialog modally; returns whether the user agreed to the install. */
    static boolean show(Window owner, InstallPlan plan, Consumer<String> openLink) {
        InstallDialog dialog = new InstallDialog(plan, openLink);
        StackPane root = new StackPane(dialog);
        root.getStyleClass().add("progress-screen");
        Scene scene = new Scene(root);
        scene.getStylesheets().add(Objects.requireNonNull(
                InstallDialog.class.getResource(JarProbeApp.STYLESHEET)).toExternalForm());
        Stage window = new Stage();
        window.setTitle(Lang.t("Server install", "Установка сервера"));
        window.initOwner(owner);
        window.initModality(Modality.APPLICATION_MODAL);
        window.setScene(scene);
        window.setMinWidth(560);
        dialog.onClose = window::close;
        window.showAndWait();
        return dialog.confirmed();
    }
}
