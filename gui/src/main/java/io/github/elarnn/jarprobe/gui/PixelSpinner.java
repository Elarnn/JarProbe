/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.gui;

import javafx.animation.Animation;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.css.PseudoClass;
import javafx.geometry.Pos;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;
import javafx.util.Duration;

/** Indicator of the active step: three squares "lighting up" in turn. Spins only while visible in the window. */
final class PixelSpinner extends HBox {

    private static final PseudoClass LIT = PseudoClass.getPseudoClass("lit");
    private static final int SQUARES = 3;

    PixelSpinner() {
        super(3);
        getStyleClass().add("pixel-spinner");
        setAlignment(Pos.CENTER);
        for (int i = 0; i < SQUARES; i++) {
            Region square = new Region();
            square.getStyleClass().add("pixel-spinner-square");
            getChildren().add(square);
        }

        int[] step = {0};
        Runnable advance = () -> {
            for (int i = 0; i < SQUARES; i++) {
                getChildren().get(i).pseudoClassStateChanged(LIT, i == step[0]);
            }
            step[0] = (step[0] + 1) % SQUARES;
        };
        advance.run();
        Timeline timeline = new Timeline(new KeyFrame(Duration.millis(260), e -> advance.run()));
        timeline.setCycleCount(Animation.INDEFINITE);
        sceneProperty().addListener((obs, was, now) -> {
            if (now == null) {
                timeline.stop();
            } else {
                timeline.play();
            }
        });
    }
}
