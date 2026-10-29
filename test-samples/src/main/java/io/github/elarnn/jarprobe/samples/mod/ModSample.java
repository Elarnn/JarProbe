package io.github.elarnn.jarprobe.samples.mod;

/**
 * A synthetic mod sample: the jar contains fabric.mod.json, META-INF/mods.toml, a mixin config
 * and a nested library. Running via main only prints a string.
 */
public final class ModSample {

    private ModSample() {
    }

    public static void main(String[] args) {
        new ExampleMod().onInitialize();
    }
}
