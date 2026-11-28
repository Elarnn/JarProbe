/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.staticanalysis.fixtures;

/** An ordinary class with legitimately short names - ObfuscatedNamesRule must not flag it. */
public class Vector3 {

    double x;
    double y;
    double z;

    Vector3 add(Vector3 other) {
        Vector3 result = new Vector3();
        result.x = x + other.x;
        result.y = y + other.y;
        result.z = z + other.z;
        return result;
    }

    double length() {
        return Math.sqrt(x * x + y * y + z * z);
    }
}
