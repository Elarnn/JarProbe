/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.gui;

import io.github.elarnn.jarprobe.cli.Scan;
import io.github.elarnn.jarprobe.core.Lang;
import javafx.animation.Animation;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.css.PseudoClass;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.OverrunStyle;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.ProgressIndicator;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.util.Duration;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;

/** Progress screen: scan steps, elapsed time and cancel. */
final class ProgressView extends StackPane {

    enum StepState { PENDING, ACTIVE, DONE, SKIPPED }

    private final Map<Scan.Phase, Step> steps = new EnumMap<>(Scan.Phase.class);
    private final Label elapsed = Ui.label(Lang.t("Elapsed 0 s", "Прошло 0 с"), "elapsed");
    private final long startNanos = System.nanoTime();
    private final Timeline ticker;

    ProgressView(Path jar, Scan.Options options, Runnable onCancel) {
        getStyleClass().add("progress-screen");

        Label title = Ui.label(Lang.t("Checking", "Идёт проверка"), "title-lg");
        HBox file = fileRow(jar);

        ProgressBar bar = new ProgressBar(ProgressIndicator.INDETERMINATE_PROGRESS);
        bar.setMaxWidth(Double.MAX_VALUE);

        VBox stepsBox = new VBox(4);
        for (Scan.Phase phase : Scan.Phase.values()) {
            Step step = new Step(title(phase), detail(phase, options));
            steps.put(phase, step);
            // The install of a server is shown only when it was allowed: an ordinary scan downloads nothing.
            if (phase != Scan.Phase.SERVER_INSTALL || options.installServer()) {
                stepsBox.getChildren().add(step);
            }
        }
        if (options.staticOnly()) {
            steps.get(Scan.Phase.DYNAMIC_RUN).set(StepState.SKIPPED, Lang.t("off - static analysis only", "отключено — только статический анализ"));
            steps.get(Scan.Phase.DUMPS_ANALYSIS).set(StepState.SKIPPED, Lang.t("no run - no classes from the runtime", "нет запуска — нет классов из рантайма"));
        }

        Button cancel = Ui.button(Lang.t("Cancel", "Отменить"), Icon.X, false);
        cancel.setOnAction(e -> {
            cancel.setDisable(true);
            cancel.setText(Lang.t("Stopping…", "Останавливаем…"));
            onCancel.run();
        });
        HBox footer = new HBox(12, elapsed, Ui.hSpacer(), cancel);
        footer.setAlignment(Pos.CENTER_LEFT);

        VBox card = new VBox(18, title, file, bar, stepsBox, footer);
        card.getStyleClass().addAll("card", "progress-card");
        card.setMaxWidth(620);
        card.setMaxHeight(USE_PREF_SIZE);
        getChildren().add(card);

        ticker = new Timeline(new KeyFrame(Duration.seconds(1), e -> elapsed.setText(
                Lang.t("Elapsed ", "Прошло ")
                        + Format.duration((System.nanoTime() - startNanos) / 1_000_000).replaceFirst("[.,]0 ", " "))));
        ticker.setCycleCount(Animation.INDEFINITE);
        ticker.play();
    }

    /** Step phase has started: the active one before it is done, one not started before it is skipped. */
    void setPhase(Scan.Phase phase) {
        for (Scan.Phase earlier : Scan.Phase.values()) {
            if (earlier.ordinal() >= phase.ordinal()) {
                break;
            }
            Step step = steps.get(earlier);
            if (step.state == StepState.ACTIVE) {
                step.set(StepState.DONE, null);
            } else if (step.state == StepState.PENDING) {
                step.set(StepState.SKIPPED, Lang.t("skipped", "пропущено"));
            }
        }
        steps.get(phase).set(StepState.ACTIVE, null);
    }

    /** What is happening inside the active step: the download and the official installer take minutes. */
    void setDetail(String text) {
        if (text == null || text.isBlank()) {
            return;
        }
        for (Step step : steps.values()) {
            if (step.state == StepState.ACTIVE) {
                step.detail(text);
            }
        }
    }

    void stop() {
        ticker.stop();
    }

    StepState state(Scan.Phase phase) {
        return steps.get(phase).state;
    }

    private static HBox fileRow(Path jar) {
        String size;
        try {
            size = Format.fileSize(Files.size(jar));
        } catch (IOException e) {
            size = Lang.t("size unknown", "размер неизвестен");
        }
        Label name = Ui.label(jar.getFileName().toString(), "file-name");
        Label path = Ui.label(size + "  ·  " + jar.toAbsolutePath(), "file-meta");
        path.setTextOverrun(OverrunStyle.LEADING_ELLIPSIS);
        VBox text = new VBox(2, name, path);
        text.setMinWidth(0);
        HBox.setHgrow(text, Priority.ALWAYS);
        HBox row = new HBox(14, Ui.iconTile(Icon.PACKAGE, 44, 22, "file-tile"), text);
        row.setAlignment(Pos.CENTER_LEFT);
        return row;
    }

    private static String title(Scan.Phase phase) {
        return switch (phase) {
            case STATIC_ANALYSIS -> Lang.t("Static analysis", "Статический анализ");
            case SERVER_INSTALL -> Lang.t("Server install", "Установка сервера");
            case DYNAMIC_RUN -> Lang.t("Run under the agent", "Запуск под агентом");
            case DUMPS_ANALYSIS -> Lang.t("Classes from the runtime", "Классы из рантайма");
            case REPORT -> Lang.t("Correlation and verdict", "Корреляция и вердикт");
        };
    }

    private static String detail(Scan.Phase phase, Scan.Options options) {
        return switch (phase) {
            case STATIC_ANALYSIS -> Lang.t("bytecode, strings, nested jars, mod metadata", "байткод, строки, вложенные jar, метаданные мода");
            case SERVER_INSTALL -> Lang.t("the official installer of the loader - when there is no fitting template", "официальный установщик загрузчика — если подходящего шаблона нет");
            case DYNAMIC_RUN -> Lang.t("a separate JVM, timeout " + options.timeout().toSeconds() + " s: network, files, processes",
                    "отдельная JVM, таймаут " + options.timeout().toSeconds() + " с: сеть, файлы, процессы");
            case DUMPS_ANALYSIS -> Lang.t("static analysis of the classes defined on the fly", "статический анализ классов, определённых на лету");
            case REPORT -> Lang.t("linking findings by class and method", "связь находок по классу и методу");
        };
    }

    /** Step row: state icon, title, description. */
    private static final class Step extends HBox {

        private final StackPane marker = new StackPane();
        private final Label detail;
        private StepState state;

        Step(String title, String detailText) {
            super(14);
            getStyleClass().add("step");
            setAlignment(Pos.CENTER_LEFT);
            marker.setMinSize(22, 22);
            marker.setMaxSize(22, 22);
            Label name = Ui.label(title, "step-title");
            // The description under the title, wrapped: the pixel font is wide and does not fit on one line.
            detail = Ui.wrapped(detailText, "step-detail");
            VBox text = new VBox(2, name, detail);
            text.setMinWidth(0);
            HBox.setHgrow(text, Priority.ALWAYS);
            getChildren().addAll(marker, text);
            set(StepState.PENDING, null);
        }

        /** Only the description, without touching the state: the spinner of the active step keeps spinning. */
        void detail(String text) {
            detail.setText(text);
        }

        void set(StepState next, String detailText) {
            state = next;
            for (StepState s : StepState.values()) {
                pseudoClassStateChanged(PseudoClass.getPseudoClass(s.name().toLowerCase(Locale.ROOT)), s == next);
            }
            if (detailText != null) {
                detail.setText(detailText);
            }
            marker.getChildren().setAll(switch (next) {
                case PENDING -> {
                    Region dot = new Region();
                    dot.getStyleClass().add("step-dot");
                    yield dot;
                }
                case ACTIVE -> new PixelSpinner();
                case DONE -> Icon.CHECK_CIRCLE.node(20);
                case SKIPPED -> Icon.MINUS.node(18);
            });
        }
    }
}
