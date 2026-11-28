/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.agent;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.VarInsnNode;

import java.lang.instrument.ClassFileTransformer;
import java.security.ProtectionDomain;

/**
 * Instruments Method.invoke and Class.forName (logging only).
 * At runtime only the final string value is visible, not how it was assembled;
 * the "string assembled at runtime" flag is determined by static analysis (stage 5).
 */
public final class ReflectionTransformer implements ClassFileTransformer {

    private static final String RECORDER = "io/github/elarnn/jarprobe/agent/boot/Recorder";

    @Override
    public byte[] transform(ClassLoader loader, String className, Class<?> classBeingRedefined,
                             ProtectionDomain protectionDomain, byte[] classfileBuffer) {
        if (className == null) {
            return null;
        }
        return switch (className) {
            case "java/lang/reflect/Method" -> AsmHooks.instrumentMethodEntries(classfileBuffer,
                    new AsmHooks.MethodHook("invoke",
                            "(Ljava/lang/Object;[Ljava/lang/Object;)Ljava/lang/Object;",
                            ReflectionTransformer::invokeHook));
            case "java/lang/Class" -> AsmHooks.instrumentMethodEntries(classfileBuffer,
                    new AsmHooks.MethodHook("forName", "(Ljava/lang/String;)Ljava/lang/Class;",
                            ReflectionTransformer::forNameHook),
                    new AsmHooks.MethodHook("forName",
                            "(Ljava/lang/String;ZLjava/lang/ClassLoader;)Ljava/lang/Class;",
                            ReflectionTransformer::forNameHook));
            default -> null;
        };
    }

    private static InsnList invokeHook() {
        InsnList hook = new InsnList();
        hook.add(new VarInsnNode(Opcodes.ALOAD, 0));
        hook.add(new MethodInsnNode(Opcodes.INVOKESTATIC, RECORDER, "onReflectiveInvoke",
                "(Ljava/lang/reflect/Method;)V", false));
        return hook;
    }

    private static InsnList forNameHook() {
        InsnList hook = new InsnList();
        hook.add(new VarInsnNode(Opcodes.ALOAD, 0));
        hook.add(new MethodInsnNode(Opcodes.INVOKESTATIC, RECORDER, "onClassForName",
                "(Ljava/lang/String;)V", false));
        return hook;
    }
}
