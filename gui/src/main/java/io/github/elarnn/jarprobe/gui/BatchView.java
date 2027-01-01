/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.gui;

import io.github.elarnn.jarprobe.cli.BatchScan;
import io.github.elarnn.jarprobe.cli.BatchScan.Row;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.*;
import javafx.stage.FileChooser;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;
import static io.github.elarnn.jarprobe.core.Lang.t;

final class BatchView extends VBox {
    private final TableView<Row> table = new TableView<>();

    /** @param runs the jars were run, not only read */
    BatchView(List<Row> rows, Consumer<Row> open, Runnable home, boolean runs) {
        super(14);
        getStyleClass().add("progress-screen");
        long high = rows.stream().filter(r -> r.points()>=60).count();
        long errors = rows.stream().filter(r -> r.report()==null).count();
        long idle = rows.stream().filter(r -> r.report()!=null && !r.report().run().executed()).count();
        var summary = Ui.label((runs ? t("Files · ","Файлов · ") : t("Static scan · ","Статическая проверка · "))+rows.size()
                +t("    High risk or above · ","    Высокий риск и выше · ")+high
                +(runs ? t("    Not run · ","    Не запускались · ")+idle : "")
                +t("    Errors · ","    Ошибки · ")+errors,"option-title");
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        table.getStyleClass().add("batch-table");
        table.setFixedCellSize(42);
        var score = column(t("Score","Баллы"),95,Row::points);
        score.setCellFactory(col -> new TableCell<>() {
            @Override protected void updateItem(Integer n,boolean empty) {
                super.updateItem(n,empty);
                setText(empty || n==null ? null : n<0 ? "—" : n.toString());
                setStyle(empty || n==null ? "" : "-fx-font-weight:bold; -fx-text-fill:"+
                        (n<0 || n>=85 ? "#981828" : n>=35 ? "#954407" : "#334925")+";");
            }
        });
        column(t("File","Файл"),290,r->Path.of(r.file()).getFileName()==null ? r.file() : Path.of(r.file()).getFileName().toString());
        column(t("Risk","Риск"),160,row -> row.report()==null ? t("Error","Ошибка") :
                switch (row.report().assessment().score().band()) {
                    case SAFE -> t("No signals","Нет признаков");
                    case LOW_RISK -> t("Low risk","Низкий риск");
                    case SUSPICIOUS -> t("Suspicious","Подозрительно");
                    case HIGH_RISK -> t("High risk","Высокий риск");
                    case MALICIOUS -> t("Malicious","Вредоносный");
                });
        if (runs) {
            column(t("Run","Запуск"),190,BatchView::startup);
            column(t("Mod events","События мода"),125,row -> row.report()==null || row.report().run().observation()==null
                    ? "—" : Integer.toString(row.report().run().observation().targetEvents()));
        } else column(t("Family / method","Семейство / метод"),235,Row::family);
        table.getItems().setAll(rows);
        score.setSortType(TableColumn.SortType.DESCENDING);
        table.getSortOrder().add(score);
        var detail = Ui.wrapped("","note-text");
        var inspect = Ui.button(t("Open report","Открыть отчёт"),Icon.FILE_TEXT,true);
        var back = Ui.button(t("New check","Новая проверка"),Icon.REFRESH,false);
        var save = Ui.button(t("Export JSON","Экспорт JSON"),Icon.DOWNLOAD,false);
        back.setOnAction(e -> home.run());
        inspect.setOnAction(e -> {
            Row row = table.getSelectionModel().getSelectedItem();
            if (row!=null && row.report()!=null) open.accept(row);
        });
        table.getSelectionModel().selectedItemProperty().addListener((o,old,row) -> {
            inspect.setDisable(row==null || row.report()==null);
            detail.setText(row==null ? "" : row.file()+(note(row)==null ? "" : " · "+note(row)));
        });
        table.setRowFactory(t -> {
            var row = new TableRow<Row>();
            row.setOnMouseClicked(e -> { if (!row.isEmpty() && e.getClickCount()==2) inspect.fire(); });
            return row;
        });
        table.setOnKeyPressed(e -> { if (e.getCode()==KeyCode.ENTER) inspect.fire(); });
        save.setOnAction(e -> {
            var picker = new FileChooser();
            picker.setInitialFileName("jarprobe-batch.json");
            picker.getExtensionFilters().add(new FileChooser.ExtensionFilter("JSON","*.json"));
            var output = picker.showSaveDialog(getScene().getWindow());
            if (output==null) return;
            try {
                BatchScan.write(rows,output.toPath());
                detail.setText(t("Saved · ","Сохранено · ")+output);
            } catch (IOException ex) { detail.setText(ex.getMessage()); }
        });
        table.getSelectionModel().selectFirst();
        var actions = new HBox(10,back,Ui.hSpacer(),save,inspect);
        actions.setAlignment(Pos.CENTER_LEFT);
        var card = new VBox(14,summary,table,detail,actions);
        card.getStyleClass().add("card");
        VBox.setVgrow(table,Priority.ALWAYS);
        VBox.setVgrow(card,Priority.ALWAYS);
        getChildren().addAll(Ui.label(t("Folder results","Результаты проверки"),"title-xl"),card);
    }

    private static String startup(Row row) {
        if (row.report()==null || !row.report().run().executed()) return t("Not run","Не запускался");
        var run = row.report().run();
        if (run.client()!=null) return t("Client · ","Клиент · ")+ready(run.client().ready());
        if (run.ranOnServer()) return t("Server · ","Сервер · ")+ready(run.server().ready());
        return t("Program","Программа");
    }

    private static String ready(boolean ready) {
        return ready ? t("ready","готов") : t("incomplete","не полностью");
    }

    /** Why the jar was not run, or what went wrong. */
    private static String note(Row row) {
        if (row.error()!=null || row.report()==null) return row.error();
        if (row.report().run().server()!=null && row.report().run().server().fellBack())
            return row.report().run().server().fallbackReason();
        return row.report().run().skippedReason();
    }

    private <T> TableColumn<Row,T> column(String title,int width,Function<Row,T> value) {
        var col = new TableColumn<Row,T>(title);
        col.setPrefWidth(width);
        col.setCellValueFactory(x -> new ReadOnlyObjectWrapper<>(value.apply(x.getValue())));
        table.getColumns().add(col);
        return col;
    }
}
