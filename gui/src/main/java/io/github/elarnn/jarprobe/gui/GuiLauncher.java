package io.github.elarnn.jarprobe.gui;

import javafx.application.Application;

/**
 * Entry point of the window. A separate class that does not extend Application itself: otherwise java, when launching
 * a jar from the classpath, requires JavaFX on the module path and does not start.
 */
public final class GuiLauncher {

    private GuiLauncher() {
    }

    public static void main(String[] args) {
        Application.launch(JarProbeApp.class, args);
    }
}
