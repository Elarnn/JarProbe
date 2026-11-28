/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.core;

import java.util.Locale;

/**
 * The language of everything JarProbe says: the window, the console, the reports. English by default; the window and
 * {@code --lang} switch it. A text is written in both languages where it is said - {@code Lang.t("Reading", "Чтение")} -
 * so the two never drift apart.
 *
 * <p>The language is read when a text is made: a report keeps the language it was built in. The system property
 * {@code jarprobe.lang} sets the starting language (the tests run in Russian through it).
 */
public enum Lang {
    EN("en", "English"),
    RU("ru", "Русский");

    private static volatile Lang current = fromProperty();

    private final String code;
    private final String title;

    Lang(String code, String title) {
        this.code = code;
        this.title = title;
    }

    /** "en", "ru": for --lang, the agent option lang= and the lang attribute of the HTML report. */
    public String code() {
        return code;
    }

    /** The name of the language in that language, for the switch in the window. */
    public String title() {
        return title;
    }

    public static Lang current() {
        return current;
    }

    public static void set(Lang lang) {
        current = lang == null ? EN : lang;
    }

    /** The text in the current language. */
    public static String t(String en, String ru) {
        return current == RU ? ru : en;
    }

    /** Russian is on: for code that builds longer texts in two branches. */
    public static boolean russian() {
        return current == RU;
    }

    /** "en"/"ru" in any case; anything else - IllegalArgumentException. */
    public static Lang of(String code) {
        String normalized = code == null ? "" : code.trim().toLowerCase(Locale.ROOT);
        for (Lang lang : values()) {
            if (lang.code.equals(normalized)) {
                return lang;
            }
        }
        throw new IllegalArgumentException(t("unknown language \"" + code + "\" (there are en and ru)",
                "неизвестный язык «" + code + "» (есть en и ru)"));
    }

    private static Lang fromProperty() {
        try {
            String property = System.getProperty("jarprobe.lang");
            return property == null || property.isBlank() ? EN : of(property);
        } catch (IllegalArgumentException | SecurityException e) {
            return EN;
        }
    }
}
