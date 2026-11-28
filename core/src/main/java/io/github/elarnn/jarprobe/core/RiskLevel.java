/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.core;

/** Risk level of a finding, in ascending order. */
public enum RiskLevel {
    /** Not a threat but reference information (for example, mod metadata). */
    INFO,
    LOW,
    MEDIUM,
    HIGH,
    CRITICAL
}
