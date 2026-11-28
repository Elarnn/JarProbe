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
import java.security.ProtectionDomain;
import java.util.Map;

/**
 * Redirects time lookups in mod code to TimeProvider so that code
 * waiting for a certain date fires. Unlike the other transformers, which insert a hook call
 * at the start of a JDK method, this one rewrites the call instructions themselves (INVOKESTATIC) inside the
 * mod classes: System.currentTimeMillis(), Instant.now() and the like start returning shifted time.
 *
 * Works only on application (mod) classes, not on the JDK: substituting time inside System/Instant
 * itself is impossible (currentTimeMillis is native, there is nothing to override its body with), and touching JDK internals
 * is dangerous anyway. So the shift is visible only to code that reads the time itself - enough for date gates.
 */
public final class TimeShiftTransformer implements ClassFileTransformer {

    private static final String TIME_PROVIDER = "io/github/elarnn/jarprobe/agent/boot/TimeProvider";

    /** key "owner.name.desc" of INVOKESTATIC -> name of the replacement method in TimeProvider (same owner and descriptor). */
    private static final Map<String, String> REDIRECTS = Map.of(
            "java/lang/System.currentTimeMillis.()J", "currentTimeMillis",
            "java/time/Instant.now.()Ljava/time/Instant;", "instantNow",
            "java/time/LocalDate.now.()Ljava/time/LocalDate;", "localDateNow",
            "java/time/LocalDateTime.now.()Ljava/time/LocalDateTime;", "localDateTimeNow",
            "java/time/ZonedDateTime.now.()Ljava/time/ZonedDateTime;", "zonedDateTimeNow");

    @Override
    public byte[] transform(ClassLoader loader, String className, Class<?> classBeingRedefined,
                             ProtectionDomain protectionDomain, byte[] classfileBuffer) {
        if (className == null || isNoise(className)) {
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
                if (insn instanceof MethodInsnNode call && call.getOpcode() == Opcodes.INVOKESTATIC) {
                    String replacement = REDIRECTS.get(call.owner + "." + call.name + "." + call.desc);
                    if (replacement != null) {
                        call.owner = TIME_PROVIDER;
                        call.name = replacement;
                        changed = true;
                    }
                }
            }
        }
        if (!changed) {
            return null;
        }
        // We change only owner/name of INVOKESTATIC with the same descriptor - the stack shape stays the same,
        // so frames need not be recomputed; the constant pool of the original class is reused.
        ClassWriter writer = new ClassWriter(reader, 0);
        classNode.accept(writer);
        return writer.toByteArray();
    }

    private static boolean isNoise(String className) {
        return className.startsWith("java/")
                || className.startsWith("jdk/")
                || className.startsWith("sun/")
                || className.startsWith("com/sun/")
                || className.startsWith("io/github/elarnn/jarprobe/agent/");
    }
}
