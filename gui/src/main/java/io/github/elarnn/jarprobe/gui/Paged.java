package io.github.elarnn.jarprobe.gui;

import io.github.elarnn.jarprobe.core.Lang;

import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;

import java.util.function.IntFunction;

/**
 * Long lists in the report are built in portions: a card is dozens of nodes, and a report with
 * a thousand events built at once freezes the window for seconds on a weak machine.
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
        int rest = total - to;
        Button more = Ui.button(Lang.t("Show " + Math.min(PAGE, rest) + " more", "Показать ещё " + Math.min(PAGE, rest)), Icon.CHEVRON_DOWN, false);
        HBox row = new HBox(10, more);
        if (rest > PAGE) {
            Button all = Ui.button(Lang.t("Show all (", "Показать все (") + rest + ")", Icon.CHEVRON_DOWN, false);
            all.setOnAction(e -> {
                target.getChildren().remove(row);
                addPortion(target, total, to, rest, item);
            });
            row.getChildren().add(all);
        }
        row.setAlignment(Pos.CENTER_LEFT);
        more.setOnAction(e -> {
            target.getChildren().remove(row);
            addPortion(target, total, to, PAGE, item);
        });
        target.getChildren().add(row);
    }
}
