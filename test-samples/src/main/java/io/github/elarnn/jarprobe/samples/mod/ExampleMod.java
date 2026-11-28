/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.samples.mod;

/** Entry point of the fake mod (entrypoints.main in fabric.mod.json). */
public class ExampleMod {

    public void onInitialize() {
        System.out.println("mod-sample: fake mod initialized");
    }
}
