package io.github.elarnn.jarprobe.cli;

/** Final verdict for the jar, in ascending order of danger. */
public enum Verdict {
    CLEAN("Угроз не найдено"),
    REVIEW("Есть что проверить"),
    SUSPICIOUS("Подозрительно"),
    DANGEROUS("Опасно");

    private final String title;

    Verdict(String title) {
        this.title = title;
    }

    public String title() {
        return title;
    }
}
