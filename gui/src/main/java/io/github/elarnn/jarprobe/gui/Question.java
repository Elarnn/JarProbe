/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.gui;

import io.github.elarnn.jarprobe.core.Lang;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

/** A question before a run: a heading, short points with icons and the buttons. Shown in the {@link Overlay}. */
final class Question extends VBox {

    private final VBox points = new VBox(12);
    private final HBox buttons = new HBox(12, Ui.hSpacer());
    private final Runnable close;
    private boolean accepted;

    Question(String title, Runnable close) {
        super(20);
        this.close = close;
        getStyleClass().addAll("card", "question");
        setPrefWidth(640);
        setMaxWidth(640);
        setMaxHeight(USE_PREF_SIZE);
        buttons.setAlignment(Pos.CENTER_RIGHT);
        getChildren().addAll(Ui.wrapped(title, "title-lg"), points, buttons);
    }

    Question point(Icon icon, String text) {
        Label label = Ui.wrapped(text, "note-text");
        HBox.setHgrow(label, Priority.ALWAYS);
        Node picture = icon.node(18);
        HBox row = new HBox(14, picture, label);
        row.setAlignment(Pos.TOP_LEFT);
        points.getChildren().add(row);
        return this;
    }

    Question link(String text, Runnable open) {
        Button link = Ui.button(text, Icon.LINK, false);
        link.getStyleClass().setAll("link-button");
        link.setOnAction(e -> open.run());
        points.getChildren().add(link);
        return this;
    }

    Question cancel() {
        Button cancel = Ui.button(Lang.t("Cancel", "Отмена"), Icon.X, false);
        cancel.setOnAction(e -> close.run());
        buttons.getChildren().add(cancel);
        return this;
    }

    Question accept(String text, Icon icon) {
        Button accept = Ui.button(text, icon, true);
        accept.setOnAction(e -> {
            accepted = true;
            close.run();
        });
        buttons.getChildren().add(accept);
        return this;
    }

    boolean accepted() {
        return accepted;
    }
}
