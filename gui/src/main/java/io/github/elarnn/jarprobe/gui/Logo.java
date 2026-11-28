package io.github.elarnn.jarprobe.gui;

import javafx.scene.Node;
import javafx.scene.SnapshotParameters;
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

    private static WritableImage bitmap() {
        WritableImage image = new WritableImage(PIXELS[0].length(), PIXELS.length);
        PixelWriter writer = image.getPixelWriter();
        for (int y = 0; y < PIXELS.length; y++) {
            for (int x = 0; x < PIXELS[y].length(); x++) {
                writer.setColor(x, y, color(PIXELS[y].charAt(x)));
            }
        }
        return image;
    }

    /** Icon of height size. */
    static Node create(double size) {
        ImageView view = new ImageView(bitmap());
        view.setSmooth(false);
        view.setPreserveRatio(true);
        view.setFitHeight(size);
        StackPane logo = new StackPane(view);
        logo.getStyleClass().add("logo");
        return logo;
    }

    /** Window icon of the required size - a snapshot of the same icon. */
    static Image image(double size) {
        SnapshotParameters parameters = new SnapshotParameters();
        parameters.setFill(Color.TRANSPARENT);
        return create(size).snapshot(parameters, null);
    }
}
