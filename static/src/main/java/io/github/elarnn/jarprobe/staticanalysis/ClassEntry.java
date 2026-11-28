/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.staticanalysis;

import org.objectweb.asm.tree.ClassNode;

/**
 * A class from the jar under inspection.
 *
 * @param location full path including nested archives: mod.jar!/META-INF/jars/lib.jar!/a/B.class
 */
public record ClassEntry(String location, ClassNode classNode) {
}
