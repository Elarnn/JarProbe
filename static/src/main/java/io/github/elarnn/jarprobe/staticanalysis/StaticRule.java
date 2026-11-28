/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.staticanalysis;

import io.github.elarnn.jarprobe.core.Finding;

import java.util.List;

/**
 * A static analysis rule. The scanner calls checkClass for every class and checkResource
 * for every other file inside the jar, including nested jars. A rule overrides only
 * what it needs; to add a rule it is enough to implement the interface and add it to DefaultRules.
 */
public interface StaticRule {

    default List<Finding> checkClass(ClassEntry entry) {
        return List.of();
    }

    default List<Finding> checkResource(ResourceEntry entry) {
        return List.of();
    }

    /**
     * A class ASM refused to parse: there is no bytecode, only the strings recovered from the constant pool.
     * Rules that work on strings should implement this as well - broken bytecode is a way to hide them.
     */
    default List<Finding> checkBrokenClass(BrokenClassEntry entry) {
        return List.of();
    }

    /**
     * The end of one scan: a rule that counts something over the whole jar (and not inside a single class)
     * reports it here and forgets what it has collected, so the same scanner can be used for the next jar.
     */
    default List<Finding> finish() {
        return List.of();
    }
}
