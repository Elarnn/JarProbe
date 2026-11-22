package io.github.elarnn.jarprobe.cli;

import io.github.elarnn.jarprobe.core.Lang;

/** Final verdict for the jar, in ascending order of danger. */
public enum Verdict {
    CLEAN("No threats found", "Угроз не найдено"),
    REVIEW("Worth checking", "Есть что проверить"),
    SUSPICIOUS("Suspicious", "Подозрительно"),
    DANGEROUS("Dangerous", "Опасно");

    private final String english;
    private final String russian;

    Verdict(String english, String russian) {
        this.english = english;
        this.russian = russian;
    }

    public String title() {
        return Lang.t(english, russian);
    }
}
