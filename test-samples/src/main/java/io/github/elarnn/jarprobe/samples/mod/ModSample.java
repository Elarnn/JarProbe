/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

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
