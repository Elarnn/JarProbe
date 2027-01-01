/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.gui;

import javafx.scene.Node;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.image.PixelWriter;
import javafx.scene.image.WritableImage;
import javafx.scene.layout.StackPane;
import javafx.scene.paint.Color;

/**
 * Application icon: a bug on a red pixel shield - what the scanner looks for. Drawn cell by cell right in the code and
 * enlarged without smoothing, so it stays "square" at any size and works as a window icon.
 */
final class Logo {

    /** k - outline and the line between the wings, l - light, r - main red, d - shadow, c - the bug, "." - transparent. */
    private static final String[] PIXELS = {
            "kkkkkkkkkkkkkkkkk",
            "klllllllllllllldk",
            "klrrrrrrrrrrrrrdk",
            "klrrrcrrrrrcrrrdk",
            "klrrrrcrrrcrrrrdk",
            "klrrrrrcccrrrrrdk",
            "klrrcrrcccrrcrrdk",
            "klrrrcccccccrrrdk",
            "klrrrccckcccrrrdk",
            "klrrrccckcccrrrdk",
            "klrrrccckcccrrrdk",
            "klrccccckcccccrdk",
            "klrrrccckcccrrrdk",
            "klrrcccckccccrrdk",
            "klrcrrcccccrrcrdk",
            ".klrrrrcccrrrrdk.",
            "..klrrrrrrrrrdk..",
            "...klrrrrrrrdk...",
            "....kkkkkkkkk....",
    };

    private Logo() {
    }

    private static Color color(char symbol) {
        return switch (symbol) {
            case 'k' -> Color.web("#2b1b10");
            case 'l' -> Color.web("#ff6b72");
            case 'r' -> Color.web("#ef323d");
            case 'd' -> Color.web("#9e1b24");
            case 'c' -> Color.web("#f6ecd0");
            default -> Color.TRANSPARENT;
        };
    }

    /** The icon with every cell drawn as a square of scale x scale pixels. */
    private static WritableImage bitmap(int scale) {
        WritableImage image = new WritableImage(PIXELS[0].length() * scale, PIXELS.length * scale);
        PixelWriter writer = image.getPixelWriter();
        for (int y = 0; y < PIXELS.length * scale; y++) {
            for (int x = 0; x < PIXELS[0].length() * scale; x++) {
                writer.setColor(x, y, color(PIXELS[y / scale].charAt(x / scale)));
            }
        }
        return image;
    }

    /**
     * Icon of height size. The cells are enlarged here and not by the view: a big icon stretched from the tiny
     * bitmap comes out blurred even without smoothing.
     */
    static Node create(double size) {
        ImageView view = new ImageView(bitmap(Math.max(1, (int) Math.ceil(size / PIXELS.length))));
        view.setSmooth(false);
        view.setPreserveRatio(true);
        view.setFitHeight(size);
        StackPane logo = new StackPane(view);
        logo.getStyleClass().add("logo");
        return logo;
    }

    /**
     * Window icon: a square with the logo in the middle. It is drawn and not taken as a snapshot of the node: JavaFX on
     * Windows silently ignores a snapshot and leaves the window with the icon of the system.
     */
    static Image image(int size) {
        int scale = size / PIXELS.length;
        int left = (size - PIXELS[0].length() * scale) / 2;
        int top = (size - PIXELS.length * scale) / 2;
        WritableImage icon = new WritableImage(size, size);
        WritableImage logo = bitmap(scale);
        icon.getPixelWriter().setPixels(left, top, (int) logo.getWidth(), (int) logo.getHeight(),
                logo.getPixelReader(), 0, 0);
        return icon;
    }
}
