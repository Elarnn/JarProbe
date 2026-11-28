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
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;

import java.util.function.IntConsumer;
import java.util.function.IntFunction;

/**
 * Long lists in the report come in portions: the first {@link #PAGE} items and buttons for the rest, so that a
 * timeline of thousands of events does not hide everything under it.
 */
final class Paged {

    static final int PAGE = 40;

    private Paged() {
    }

    /** Adds the first portion of items to the target and, if there are more, a row of buttons for the rest. */
    static void fill(VBox target, int total, IntFunction<Node> item) {
        addPortion(target, total, 0, PAGE, item);
    }

    private static void addPortion(VBox target, int total, int from, int count, IntFunction<Node> item) {
        int to = Math.min(total, from + count);
        for (int i = from; i < to; i++) {
            target.getChildren().add(item.apply(i));
        }
        if (to >= total) {
            return;
        }
        HBox[] row = new HBox[1];
        row[0] = buttons(total - to, next -> {
            target.getChildren().remove(row[0]);
            addPortion(target, total, to, next, item);
        });
        target.getChildren().add(row[0]);
    }

    /**
     * "Show N more" and, when more than a portion is left, "Show all": the button gives how many items to add.
     *
     * @param rest how many items are not shown yet
     */
    static HBox buttons(int rest, IntConsumer show) {
        Button more = Ui.button(Lang.t("Show " + Math.min(PAGE, rest) + " more", "Показать ещё " + Math.min(PAGE, rest)), Icon.CHEVRON_DOWN, false);
        more.setOnAction(e -> show.accept(PAGE));
        HBox row = new HBox(10, more);
        if (rest > PAGE) {
            Button all = Ui.button(Lang.t("Show all (", "Показать все (") + rest + ")", Icon.CHEVRON_DOWN, false);
            all.setOnAction(e -> show.accept(rest));
            row.getChildren().add(all);
        }
        row.setAlignment(Pos.CENTER_LEFT);
        return row;
    }
}
