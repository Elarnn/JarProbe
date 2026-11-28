/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.samples.modlib;

/**
 * An imitation of an obfuscated class in a mod's nested library: short names and
 * a fake Discord webhook address. The network is not used - the string is only returned.
 */
public class a {

    static final String b = "https://discord.com/api/webhooks/000000000000000000/jarprobe-fake-token";
    static int c;

    public static String d() {
        c++;
        return b;
    }
}
