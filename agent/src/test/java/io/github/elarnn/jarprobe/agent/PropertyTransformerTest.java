/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.agent;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.MethodInsnNode;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PropertyTransformerTest {

    private static final String PROBE = "io/github/elarnn/jarprobe/agent/boot/EnvironmentProbe";

    @Test
    void systemGetPropertyKeepsItsDescriptor() {
        MethodInsnNode call = new MethodInsnNode(Opcodes.INVOKESTATIC, "java/lang/System", "getProperty",
                "(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;", false);

        assertTrue(PropertyTransformer.redirect(call));
        assertEquals(PROBE, call.owner);
        assertEquals("(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;", call.desc);
    }

    @Test
    void propertiesGetPropertyBecomesStaticWithReceiverAsFirstArgument() {
        MethodInsnNode call = new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "java/util/Properties", "getProperty",
                "(Ljava/lang/String;)Ljava/lang/String;", false);

        assertTrue(PropertyTransformer.redirect(call));
        assertEquals(Opcodes.INVOKESTATIC, call.getOpcode());
        assertEquals(PROBE, call.owner);
        assertEquals("(Ljava/util/Properties;Ljava/lang/String;)Ljava/lang/String;", call.desc);
    }

    @Test
    void otherCallsAreLeftAlone() {
        assertFalse(PropertyTransformer.redirect(new MethodInsnNode(Opcodes.INVOKESTATIC, "java/lang/System",
                "getenv", "(Ljava/lang/String;)Ljava/lang/String;", false)));
        assertFalse(PropertyTransformer.redirect(new MethodInsnNode(Opcodes.INVOKESTATIC, "java/lang/Integer",
                "getInteger", "(Ljava/lang/String;)Ljava/lang/Integer;", false)));
        assertFalse(PropertyTransformer.redirect(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "com/example/Config",
                "getProperty", "(Ljava/lang/String;)Ljava/lang/String;", false)));
    }

    @Test
    void prefilterLooksForTheMethodName() {
        byte[] marker = "getProperty".getBytes(StandardCharsets.US_ASCII);
        assertTrue(PropertyTransformer.contains("..System.getProperty..".getBytes(StandardCharsets.US_ASCII), marker));
        assertFalse(PropertyTransformer.contains("getPropert".getBytes(StandardCharsets.US_ASCII), marker));
    }
}
