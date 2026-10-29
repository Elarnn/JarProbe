package io.github.elarnn.jarprobe.staticanalysis;

/**
 * A file from the jar under inspection that is neither a class nor a nested archive.
 *
 * @param location full path including nested archives: mod.jar!/META-INF/jars/lib.jar!/fabric.mod.json
 * @param name     path inside its own archive: fabric.mod.json, META-INF/mods.toml
 */
public record ResourceEntry(String location, String name, byte[] content) {
}
