/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.staticanalysis.fixtures;

import java.io.IOException;

/** A dangerous API through a method reference - compiled to invokedynamic, not a direct call. Not executed. */
public class MethodReferences {

    interface Command {
        Process run(String[] command) throws IOException;
    }

    Command launcher() {
        return Runtime.getRuntime()::exec;
    }
}
