/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.agent;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import java.lang.instrument.ClassFileTransformer;
import java.nio.charset.StandardCharsets;
import java.security.ProtectionDomain;
import java.util.Set;

/**
 * Redirects reads of system properties in mod code to EnvironmentProbe (stage 13): it records reads of
 * os.name, java.vm.name and java.vm.vendor and, with "hide the virtual machine" enabled, returns neutral values.
 *
 * Like TimeShiftTransformer, it rewrites the call instructions in application classes, not the JDK methods:
 * the JDK keeps reading the real properties. System.getProperty(key[, default]) stays INVOKESTATIC with a new owner;
 * Properties.getProperty(key[, default]) becomes INVOKESTATIC EnvironmentProbe.getProperty(properties, key[, default]) -
 * the receiver turns into the first argument, the stack shape does not change.
 */
public final class PropertyTransformer implements ClassFileTransformer {

    private static final String ENVIRONMENT_PROBE = "io/github/elarnn/jarprobe/agent/boot/EnvironmentProbe";
    private static final byte[] MARKER = "getProperty".getBytes(StandardCharsets.US_ASCII);

    private static final Set<String> SYSTEM_DESCRIPTORS = Set.of(
            "(Ljava/lang/String;)Ljava/lang/String;",
            "(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;");

    @Override
    public byte[] transform(ClassLoader loader, String className, Class<?> classBeingRedefined,
                             ProtectionDomain protectionDomain, byte[] classfileBuffer) {
        if (className == null || isNoise(className) || !contains(classfileBuffer, MARKER)) {
            return null;
        }
        ClassReader reader = new ClassReader(classfileBuffer);
        ClassNode classNode = new ClassNode();
        reader.accept(classNode, 0);

        boolean changed = false;
        for (MethodNode method : classNode.methods) {
            if (method.instructions == null) {
                continue;
            }
            for (var insn : method.instructions) {
                if (insn instanceof MethodInsnNode call && redirect(call)) {
                    changed = true;
                }
            }
        }
        if (!changed) {
            return null;
        }
        // The stack effect of every rewritten call is the same, so frames need not be recomputed.
        ClassWriter writer = new ClassWriter(reader, 0);
        classNode.accept(writer);
        return writer.toByteArray();
    }

    static boolean redirect(MethodInsnNode call) {
        if (!call.name.equals("getProperty") || !SYSTEM_DESCRIPTORS.contains(call.desc)) {
            return false;
        }
        if (call.getOpcode() == Opcodes.INVOKESTATIC && call.owner.equals("java/lang/System")) {
            call.owner = ENVIRONMENT_PROBE;
            return true;
        }
        if (call.getOpcode() == Opcodes.INVOKEVIRTUAL && call.owner.equals("java/util/Properties")) {
            call.setOpcode(Opcodes.INVOKESTATIC);
            call.owner = ENVIRONMENT_PROBE;
            call.desc = "(Ljava/util/Properties;" + call.desc.substring(1);
            call.itf = false;
            return true;
        }
        return false;
    }

    /** Cheap prefilter: a class without the string "getProperty" in its constant pool has nothing to rewrite. */
    static boolean contains(byte[] bytes, byte[] marker) {
        outer:
        for (int i = 0; i <= bytes.length - marker.length; i++) {
            for (int j = 0; j < marker.length; j++) {
                if (bytes[i + j] != marker[j]) {
                    continue outer;
                }
            }
            return true;
        }
        return false;
    }

    private static boolean isNoise(String className) {
        return className.startsWith("java/")
                || className.startsWith("jdk/")
                || className.startsWith("sun/")
                || className.startsWith("com/sun/")
                || className.startsWith("io/github/elarnn/jarprobe/agent/");
    }
}
