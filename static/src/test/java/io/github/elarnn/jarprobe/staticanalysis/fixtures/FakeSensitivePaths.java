/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.staticanalysis.fixtures;

/** A fake "sensitive" path for testing SensitivePathRule through configuration. Not executed. */
public class FakeSensitivePaths {

    String tokensPath(String home) {
        return home + "\\jarprobe-fake-app\\Local Storage\\tokens.ldb";
    }

    String ordinaryPath() {
        return "config/settings.json";
    }
}
