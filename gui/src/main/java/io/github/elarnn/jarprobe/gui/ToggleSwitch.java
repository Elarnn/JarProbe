/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.gui;

import javafx.animation.TranslateTransition;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.css.PseudoClass;
import javafx.geometry.Pos;
import javafx.scene.Cursor;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.util.Duration;

/** A "lever" switch with a square thumb: JavaFX has none, and CheckBox clashes with the style. */
final class ToggleSwitch extends StackPane {

    private static final PseudoClass SELECTED = PseudoClass.getPseudoClass("selected");
    /** Track width 46, margins of 4 each, thumb 16 - thumb travel is 22. */
    private static final double TRAVEL = 22;

    private final BooleanProperty selected = new SimpleBooleanProperty(this, "selected");

    ToggleSwitch() {
        getStyleClass().add("toggle-switch");
        Region thumb = new Region();
        thumb.getStyleClass().add("thumb");
        StackPane.setAlignment(thumb, Pos.CENTER_LEFT);
        getChildren().add(thumb);

        TranslateTransition slide = new TranslateTransition(Duration.millis(100), thumb);
        selected.addListener((obs, was, on) -> {
            pseudoClassStateChanged(SELECTED, on);
            slide.stop();
            slide.setToX(on ? TRAVEL : 0);
            slide.play();
        });

        setCursor(Cursor.HAND);
        setFocusTraversable(true);
        setOnMouseClicked(e -> toggle());
        setOnKeyPressed(e -> {
            if (e.getCode() == KeyCode.SPACE || e.getCode() == KeyCode.ENTER) {
                toggle();
                e.consume();
            }
        });
    }

    void toggle() {
        selected.set(!selected.get());
    }

    BooleanProperty selectedProperty() {
        return selected;
    }

    boolean isSelected() {
        return selected.get();
    }
}
