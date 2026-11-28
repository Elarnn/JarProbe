/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.core;

/** Kind of suspicious behavior. */
public enum Category {
    NETWORK,
    FILE,
    PROCESS,
    CLASS_LOADING,
    REFLECTION,
    OBFUSCATION,
    /** Analysis evasion: checks for a virtual machine or analysis tools before doing the real work. */
    ANALYSIS_EVASION,
    /** Information about the jar itself: Fabric/Forge mod metadata, entry points. */
    METADATA
}
