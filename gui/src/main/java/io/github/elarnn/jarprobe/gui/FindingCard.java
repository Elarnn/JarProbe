/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.gui;

import io.github.elarnn.jarprobe.cli.ReportSections;
import io.github.elarnn.jarprobe.core.Finding;
import io.github.elarnn.jarprobe.core.Lang;
import io.github.elarnn.jarprobe.core.RiskLevel;
import javafx.geometry.Pos;
import javafx.geometry.VPos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.OverrunStyle;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

import java.util.List;

/** Card of a single finding: risk, category, description, place in the code, collapsible stack. */
final class FindingCard {

    private FindingCard() {
    }

    /** @param dynamic show the run label (ordinary or forced) */
    static HBox create(Finding finding, boolean dynamic) {
        return create(finding, dynamic, 1);
    }

    /** @param count how many identical events were collapsed into this card; 1 - nothing was collapsed */
    static HBox create(Finding finding, boolean dynamic, int count) {
        String risk = Format.riskClass(finding.risk());

        // FlowPane: in a narrow column the run label wraps to a new line instead of squeezing the risk badge.
        FlowPane badges = new FlowPane(8, 4, riskBadge(finding.risk()),
                Ui.label(Format.categoryLabel(finding.category()), "cat-label"));
        badges.setAlignment(Pos.CENTER_LEFT);
        badges.setRowValignment(VPos.CENTER);
        if (dynamic) {
            badges.getChildren().add(triggerBadge(finding));
        }
        if (count > 1) {
            badges.getChildren().add(Ui.label("× " + count, "badge", "badge-repeat"));
        }

        VBox body = new VBox(6, badges, Ui.wrapped(finding.description(), "finding-desc"));
        body.setMinWidth(0);
        HBox.setHgrow(body, Priority.ALWAYS);
        String where = Format.location(finding);
        if (where != null) {
            body.getChildren().add(Ui.wrapped(where, "finding-where", "mono"));
        }
        path(body, Lang.t("dump: ", "дамп: "), ReportSections.evidence(finding, "dump="));
        path(body, Lang.t("file: ", "файл: "), ReportSections.evidence(finding, "location="));
        List<String> frames = ReportSections.stackFrames(finding);
        if (!frames.isEmpty()) {
            body.getChildren().add(stack(frames));
        }

        HBox card = new HBox(12, Ui.iconTile(Format.categoryIcon(finding.category()), 34, 17, "cat-tile"), body);
        card.getStyleClass().addAll("finding", risk);
        return card;
    }

    static Label riskBadge(RiskLevel risk) {
        return Ui.label(Format.riskLabel(risk), "badge", Format.riskClass(risk));
    }

    private static Label triggerBadge(Finding finding) {
        String trigger = Format.triggerLabel(finding);
        if (trigger == null) {
            return Ui.label(Lang.t("natural run", "обычный запуск"), "badge", "badge-natural");
        }
        Label badge = Ui.label(trigger, "badge", "badge-forced");
        badge.setGraphic(Icon.ZAP.node(12));
        return badge;
    }

    private static void path(VBox body, String prefix, String value) {
        if (value == null) {
            return;
        }
        Label label = Ui.label(prefix + value, "finding-path");
        // The end of the path (file name and class) matters more than the beginning.
        label.setTextOverrun(OverrunStyle.LEADING_ELLIPSIS);
        label.setTooltip(new Tooltip(value));
        label.setMinWidth(0);
        body.getChildren().add(label);
    }

    /** The "Call stack" button and the list of frames hidden under it. */
    private static VBox stack(List<String> frames) {
        VBox list = new VBox(2);
        list.getStyleClass().add("stack-box");
        list.setVisible(false);
        list.managedProperty().bind(list.visibleProperty());

        Button toggle = new Button(Lang.t("Call stack · ", "Стек вызовов · ") + frames.size(), Icon.CHEVRON_RIGHT.node(14));
        toggle.getStyleClass().add("link-button");
        toggle.setOnAction(e -> {
            boolean open = !list.isVisible();
            if (open && list.getChildren().isEmpty()) {
                // Frames are labels too; they are created on the first opening, not for every card up front.
                for (String frame : frames) {
                    Label line = Ui.label(frame, "stack-frame", "mono");
                    line.setMinWidth(0);
                    list.getChildren().add(line);
                }
            }
            list.setVisible(open);
            toggle.setGraphic((open ? Icon.CHEVRON_DOWN : Icon.CHEVRON_RIGHT).node(14));
        });
        return new VBox(6, toggle, list);
    }
}
