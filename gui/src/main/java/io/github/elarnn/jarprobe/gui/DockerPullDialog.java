package io.github.elarnn.jarprobe.gui;

import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.Modality;
import javafx.stage.Stage;
import javafx.stage.Window;

import java.util.Objects;

/**
 * The consent dialog before the Docker sandbox downloads its image (stage 18): which image, from where and how much.
 * Nothing is downloaded while it is on the screen, and nothing at all when the user declines.
 */
final class DockerPullDialog extends VBox {

    private final Button pull = Ui.button("Скачать образ", Icon.DOWNLOAD, true);
    private final Button cancel = Ui.button("Не скачивать", Icon.X, false);
    private boolean confirmed;
    private Runnable onClose = () -> {
    };

    DockerPullDialog(String image) {
        super(16);
        getStyleClass().addAll("card", "install-dialog");
        setMaxWidth(640);
        setMaxHeight(USE_PREF_SIZE);

        getChildren().add(Ui.wrapped("Скачать образ песочницы?", "title-lg"));
        getChildren().add(Ui.wrapped("В Docker нет образа " + image + ", в котором песочница запускает jar. "
                + "Docker скачает этот официальный образ Eclipse Temurin с Docker Hub — около 100 МБ, один раз: "
                + "дальше он берётся из Docker.", "option-hint"));
        Label note = Ui.wrapped("Без образа jar не запускается вовсе — ни в контейнере, ни на этой машине: отчёт "
                + "будет построен только по статическому анализу.", "option-warning");
        note.setGraphic(Icon.ALERT.node(16));
        getChildren().add(note);

        pull.setOnAction(e -> {
            confirmed = true;
            onClose.run();
        });
        cancel.setOnAction(e -> onClose.run());
        HBox buttons = new HBox(12, Ui.hSpacer(), cancel, pull);
        buttons.setAlignment(Pos.CENTER_RIGHT);
        getChildren().add(buttons);
    }

    boolean confirmed() {
        return confirmed;
    }

    Button pullButton() {
        return pull;
    }

    /** Shows the dialog modally; returns whether the user allowed the download. */
    static boolean show(Window owner, String image) {
        DockerPullDialog dialog = new DockerPullDialog(image);
        StackPane root = new StackPane(dialog);
        root.getStyleClass().add("progress-screen");
        Scene scene = new Scene(root);
        scene.getStylesheets().add(Objects.requireNonNull(
                DockerPullDialog.class.getResource(JarProbeApp.STYLESHEET)).toExternalForm());
        Stage window = new Stage();
        window.setTitle("Образ песочницы Docker");
        window.initOwner(owner);
        window.initModality(Modality.APPLICATION_MODAL);
        window.setScene(scene);
        window.setMinWidth(520);
        dialog.onClose = window::close;
        window.showAndWait();
        return dialog.confirmed();
    }
}
