/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.gui;

import javafx.scene.text.Font;

import java.io.IOException;
import java.io.InputStream;

/**
 * Monocraft pixel font (SIL OFL 1.1, the license lies next to the font). It is in the resources
 * rather than taken from the system so the window looks the same on any machine. The font grid is 1/9 em,
 * so pixels are even at sizes that are multiples of 4.5 px (9, 13.5, 18, 27).
 */
final class Fonts {

    private static final String DIR = "/io/github/elarnn/jarprobe/gui/fonts/";
    private static boolean loaded;

    private Fonts() {
    }

    /** Registers the regular and bold faces; in CSS the font is available as "Monocraft". */
    static synchronized void load() {
        if (loaded) {
            return;
        }
        for (String file : new String[] {"Monocraft.ttf", "Monocraft-Bold.ttf"}) {
            try (InputStream in = Fonts.class.getResourceAsStream(DIR + file)) {
                if (in == null || Font.loadFont(in, 13.5) == null) {
                    System.err.println("JarProbe: could not load the font " + file + ", the default font is used");
                }
            } catch (IOException e) {
                System.err.println("JarProbe: could not read the font " + file + ": " + e.getMessage());
            }
        }
        loaded = true;
    }
}
