/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.staticanalysis;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The tolerant constant pool reader: it must return what it can and never throw. */
class ConstantPoolTest {

    @Test
    void readsAnIntactPoolByTheHeader() {
        ConstantPool pool = ConstantPool.read(BrokenClasses.valid());

        assertTrue(pool.complete());
        assertEquals(61, pool.majorVersion());
        assertTrue(pool.strings().contains(BrokenClasses.URL), pool.strings().toString());
        assertTrue(pool.strings().contains(BrokenClasses.SENSITIVE_PATH), pool.strings().toString());
    }

    @Test
    void recoversStringsWhenThePoolCannotBeWalked() {
        ConstantPool pool = ConstantPool.read(BrokenClasses.withUnknownPoolTag());

        assertFalse(pool.complete());
        assertTrue(pool.strings().contains(BrokenClasses.URL), pool.strings().toString());
        assertTrue(pool.strings().contains(BrokenClasses.SENSITIVE_PATH), pool.strings().toString());
    }

    @Test
    void survivesTruncatedBytecode() {
        byte[] truncated = Arrays.copyOf(BrokenClasses.valid(), 24);

        ConstantPool pool = ConstantPool.read(truncated);

        assertFalse(pool.complete());
    }

    @Test
    void findsNothingInDataThatIsNotAClass() {
        ConstantPool pool = ConstantPool.read("просто текст в файле".getBytes(StandardCharsets.UTF_8));

        assertFalse(pool.complete());
        assertEquals(0, pool.majorVersion());
        assertTrue(pool.strings().isEmpty(), pool.strings().toString());
    }
}
