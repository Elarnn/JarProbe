/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.gui;

import javafx.animation.FadeTransition;
import javafx.animation.ParallelTransition;
import javafx.animation.TranslateTransition;
import javafx.geometry.Bounds;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.util.Duration;

import java.util.function.BooleanSupplier;

/**
 * The layer over the whole window for a question or a panel dropped down from a button, instead of separate windows.
 * While it is open nothing under it reacts to the mouse or the keyboard.
 */
final class Overlay extends StackPane {

    private static final double MARGIN = 16;

    private boolean dropDown;
    private BooleanSupplier dismissible = () -> true;
    private Runnable onClosed = () -> {
    };

    Overlay() {
        getStyleClass().add("overlay");
        setVisible(false);
        setOnMouseClicked(e -> {
            // A click past a question is likely a slip; it closes only a dropped down panel.
            if (dropDown && e.getTarget() == this) {
                dismiss();
            }
        });
    }

    boolean isOpen() {
        return isVisible();
    }

    /** A question in the middle of the window; onClosed runs after any answer, including Esc. */
    void ask(Region card, Runnable onClosed) {
        open(card, false, () -> true, onClosed);
        StackPane.setAlignment(card, Pos.CENTER);
        StackPane.setMargin(card, new Insets(MARGIN));
    }

    /** @param dismissible whether Esc and a click outside may close the panel now */
    void dropDown(Region panel, Node button, BooleanSupplier dismissible) {
        open(panel, true, dismissible, () -> {
        });
        Bounds anchor = sceneToLocal(button.localToScene(button.getBoundsInLocal()));
        StackPane.setAlignment(panel, Pos.TOP_RIGHT);
        // The button keeps its distance to the right edge, so the panel stays under it in a resized window.
        StackPane.setMargin(panel, new Insets(anchor.getMaxY() + 6, getWidth() - anchor.getMaxX(), MARGIN, MARGIN));

        FadeTransition fade = new FadeTransition(Duration.millis(140), panel);
        fade.setFromValue(0);
        fade.setToValue(1);
        TranslateTransition slide = new TranslateTransition(Duration.millis(140), panel);
        slide.setFromY(-18);
        slide.setToY(0);
        new ParallelTransition(fade, slide).play();
    }

    private void open(Region panel, boolean dropDown, BooleanSupplier dismissible, Runnable onClosed) {
        this.dropDown = dropDown;
        this.dismissible = dismissible;
        this.onClosed = onClosed;
        getStyleClass().remove("overlay-dim");
        if (!dropDown) {
            getStyleClass().add("overlay-dim");
        }
        getChildren().setAll(panel);
        setVisible(true);
        panel.requestFocus();
    }

    void close() {
        setVisible(false);
        getChildren().clear();
        onClosed.run();
    }

    private void dismiss() {
        if (dismissible.getAsBoolean()) {
            close();
        }
    }

    /** A filter of the scene: Esc closes, and the keys do not reach the controls left under the layer. */
    void filterKey(KeyEvent event) {
        if (!isOpen()) {
            return;
        }
        if (event.getCode() == KeyCode.ESCAPE) {
            event.consume();
            if (event.getEventType() == KeyEvent.KEY_PRESSED) {
                dismiss();
            }
        } else if (event.getCode() != KeyCode.TAB && !(event.getTarget() instanceof Node node && contains(node))) {
            event.consume();
        }
    }

    private boolean contains(Node node) {
        for (Node n = node; n != null; n = n.getParent()) {
            if (n == this) {
                return true;
            }
        }
        return false;
    }
}
