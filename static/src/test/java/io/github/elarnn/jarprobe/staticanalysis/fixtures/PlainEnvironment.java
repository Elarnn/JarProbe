/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.staticanalysis.fixtures;

/** An ordinary use of system properties and a lone "xen" inside a word: AnalysisEvasionRule must stay silent. Not executed. */
public class PlainEnvironment {

    String home() {
        return System.getProperty("user.home");
    }

    String element() {
        // "xenon" is a chemical element, not a hypervisor; the word has no VM marker of its own.
        System.getProperty("os.name");
        return "xenon";
    }
}
