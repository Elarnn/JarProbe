/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli;

import java.lang.reflect.Method;

/**
 * Started in a JVM of its own with the libraries of a prepared client: can this system give Minecraft a window?
 * Without OpenGL 3.2 the game shows a message box and waits for a click, which looks like a hang from outside.
 * The mod is not on the class path here. Reflection, because JarProbe itself does not depend on LWJGL.
 */
public final class GraphicsProbe {

    static final String READY = "JARPROBE-GRAPHICS-READY";

    private static final int CLIENT_API = 0x22001;
    private static final int OPENGL_API = 0x30001;
    private static final int VERSION_MAJOR = 0x22002;
    private static final int VERSION_MINOR = 0x22003;
    private static final int FORWARD_COMPAT = 0x22006;
    private static final int PROFILE = 0x22008;
    private static final int CORE_PROFILE = 0x32001;
    private static final int VISIBLE = 0x20004;

    private GraphicsProbe() {
    }

    public static void main(String[] args) throws Exception {
        Class<?> glfw = Class.forName("org.lwjgl.glfw.GLFW");
        if (!(boolean) glfw.getMethod("glfwInit").invoke(null)) {
            System.out.println("GLFW " + error(glfw));
            System.exit(1);
        }
        Method hint = glfw.getMethod("glfwWindowHint", int.class, int.class);
        // The same hints as in the game, only the window stays hidden.
        int[][] hints = {{CLIENT_API, OPENGL_API}, {VERSION_MAJOR, 3}, {VERSION_MINOR, 2},
                {PROFILE, CORE_PROFILE}, {FORWARD_COMPAT, 1}, {VISIBLE, 0}};
        for (int[] pair : hints) {
            hint.invoke(null, pair[0], pair[1]);
        }
        long window = (long) glfw.getMethod("glfwCreateWindow", int.class, int.class, CharSequence.class,
                long.class, long.class).invoke(null, 64, 64, "JarProbe", 0L, 0L);
        System.out.println(window == 0 ? "GLFW " + error(glfw) : READY);
        System.exit(window == 0 ? 1 : 0);
    }

    private static String error(Class<?> glfw) throws ReflectiveOperationException {
        Class<?> pointers = Class.forName("org.lwjgl.PointerBuffer");
        Object text = pointers.getMethod("allocateDirect", int.class).invoke(null, 1);
        Object code = glfw.getMethod("glfwGetError", pointers).invoke(null, text);
        Object message = pointers.getMethod("getStringUTF8", int.class).invoke(text, 0);
        return code + ": " + message;
    }
}
