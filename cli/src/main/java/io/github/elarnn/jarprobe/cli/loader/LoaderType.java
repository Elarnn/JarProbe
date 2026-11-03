package io.github.elarnn.jarprobe.cli.loader;

/** Type of the mod loader, determined from the metadata in the jar. */
public enum LoaderType {
    FABRIC("Fabric"),
    FORGE("Forge"),
    NEOFORGE("NeoForge");

    private final String title;

    LoaderType(String title) {
        this.title = title;
    }

    /** Name for the report: «Fabric», «Forge», «NeoForge». */
    public String title() {
        return title;
    }
}
