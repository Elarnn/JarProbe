/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.gui;

import javafx.scene.Group;
import javafx.scene.Node;
import javafx.scene.layout.Pane;
import javafx.scene.paint.Color;
import javafx.scene.shape.SVGPath;
import javafx.scene.shape.StrokeLineCap;
import javafx.scene.shape.StrokeLineJoin;
import javafx.scene.transform.Scale;

/**
 * Outline icons 24x24 with a 2 px line, drawn with SVG paths right in the code - no fonts
 * and no icon libraries. The line color is set from CSS: .icon-path { -fx-stroke: ... }.
 */
enum Icon {
    SHIELD(Paths.SHIELD),
    SHIELD_CHECK(Paths.SHIELD + "M9 12l2 2 4-4"),
    SHIELD_QUESTION(Paths.SHIELD + "M9.6 9.2a2.5 2.5 0 0 1 4.8 1c0 1.6-2.4 2-2.4 3.3M12 16.6h.01"),
    SHIELD_ALERT(Paths.SHIELD + "M12 8v4.5M12 16.5h.01"),
    SHIELD_X(Paths.SHIELD + "M14.5 9.5l-5 5M9.5 9.5l5 5"),
    UPLOAD("M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4M17 8l-5-5-5 5M12 3v12"),
    DOWNLOAD("M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4M7 10l5 5 5-5M12 15V3"),
    PACKAGE("M16.5 9.4L7.5 4.2M21 16V8a2 2 0 0 0-1-1.7l-7-4a2 2 0 0 0-2 0l-7 4A2 2 0 0 0 3 8v8a2 2 0 0 0 1 1.7l7 4"
            + "a2 2 0 0 0 2 0l7-4a2 2 0 0 0 1-1.7zM3.3 7L12 12l8.7-5M12 22V12"),
    FOLDER("M3 7a2 2 0 0 1 2-2h4l2 2h8a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z"),
    GLOBE(Paths.CIRCLE + "M2 12h20M12 2a15.3 15.3 0 0 1 4 10 15.3 15.3 0 0 1-4 10 15.3 15.3 0 0 1-4-10 15.3 15.3 0 0 1 4-10z"),
    FILE_TEXT("M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8zM14 2v6h6M16 13H8M16 17H8M10 9H8"),
    TERMINAL("M4 17l6-6-6-6M12 19h8"),
    LAYERS("M12 2L2 7l10 5 10-5zM2 17l10 5 10-5M2 12l10 5 10-5"),
    CODE("M16 18l6-6-6-6M8 6l-6 6 6 6"),
    HASH("M4 9h16M4 15h16M10 3L8 21M16 3l-2 18"),
    EYE_OFF("M17.94 17.94A10.07 10.07 0 0 1 12 20c-7 0-11-8-11-8a18.45 18.45 0 0 1 5.06-5.94M9.9 4.24A9.12 9.12 0 0 1 12 4c7 0 11 8 11 8a18.5 18.5 0 0 1-2.16 3.19m-6.72-1.07a3 3 0 1 1-4.24-4.24M1 1l22 22"),
    TAG("M12 2H2v10l9.3 9.3a1 1 0 0 0 1.4 0l8.6-8.6a1 1 0 0 0 0-1.4zM7 7h.01"),
    INFO(Paths.CIRCLE + "M12 16v-4M12 8h.01"),
    CHECK_CIRCLE(Paths.CIRCLE + "M8 12l3 3 5-6"),
    MINUS("M5 12h14"),
    TRASH("M3 6h18M8 6V3h8v3M5 6l1 15h12l1-15M10 11v6M14 11v6"),
    X("M18 6L6 18M6 6l12 12"),
    ALERT("M10.3 3.9L1.8 18a2 2 0 0 0 1.7 3h17a2 2 0 0 0 1.7-3L13.7 3.9a2 2 0 0 0-3.4 0zM12 9v4M12 17h.01"),
    LINK("M10 13a5 5 0 0 0 7.5.5l3-3a5 5 0 0 0-7-7l-1.7 1.7M14 11a5 5 0 0 0-7.5-.5l-3 3a5 5 0 0 0 7 7l1.7-1.7"),
    CLOCK(Paths.CIRCLE + "M12 6v6l4 2"),
    SEARCH("M3 11a8 8 0 1 0 16 0a8 8 0 1 0-16 0M21 21l-4.3-4.3"),
    ACTIVITY("M22 12h-4l-3 9L9 3l-3 9H2"),
    PLAY("M6 3l14 9-14 9z"),
    ZAP("M13 2L3 14h9l-1 8 10-12h-9z"),
    REFRESH("M3 12a9 9 0 0 1 15-6.7L21 8M21 3v5h-5M21 12a9 9 0 0 1-15 6.7L3 16M3 21v-5h5"),
    CHEVRON_RIGHT("M9 18l6-6-6-6"),
    CHEVRON_DOWN("M6 9l6 6 6-6");

    private static final double VIEWBOX = 24;

    private final String path;

    Icon(String path) {
        this.path = path;
    }

    /** An icon of size size x size; the line scales together with it. */
    Node node(double size) {
        SVGPath svg = new SVGPath();
        svg.setContent(path);
        svg.setFill(Color.TRANSPARENT);
        svg.setStroke(Color.web("#e7eaf0"));
        svg.setStrokeWidth(2.4);
        // Square ends and sharp corners fit the pixel theme; without smoothing the edges come out "stepped".
        svg.setStrokeLineCap(StrokeLineCap.SQUARE);
        svg.setStrokeLineJoin(StrokeLineJoin.MITER);
        svg.setSmooth(false);
        svg.getStyleClass().add("icon-path");
        double scale = size / VIEWBOX;
        svg.getTransforms().add(new Scale(scale, scale, 0, 0));

        // Pane does not move its children: the path stays in 0..size coordinates.
        Pane box = new Pane(new Group(svg));
        box.getStyleClass().add("icon");
        box.setMinSize(size, size);
        box.setPrefSize(size, size);
        box.setMaxSize(size, size);
        return box;
    }

    /** Shared path parts; in a separate class because enum constants cannot see its own static fields. */
    private static final class Paths {
        static final String SHIELD = "M12 22s8-4 8-10V5l-8-3-8 3v7c0 6 8 10 8 10z";
        static final String CIRCLE = "M2 12a10 10 0 1 0 20 0a10 10 0 1 0-20 0";
    }
}
