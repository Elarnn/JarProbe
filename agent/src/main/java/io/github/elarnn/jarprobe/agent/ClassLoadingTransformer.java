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
 * Instruments the points where classes are defined dynamically:
 * ClassLoader.defineClass (byte[] and ByteBuffer variants) and MethodHandles.Lookup.defineClass.
 * URLClassLoader is not handled separately: it does not override the class definition mechanism itself
 * but calls the inherited ClassLoader.defineClass, so the hook on ClassLoader covers it too.
 */
public final class ClassLoadingTransformer implements ClassFileTransformer {

    private static final String RECORDER = "io/github/elarnn/jarprobe/agent/boot/Recorder";

    @Override
    public byte[] transform(ClassLoader loader, String className, Class<?> classBeingRedefined,
                             ProtectionDomain protectionDomain, byte[] classfileBuffer) {
        if (className == null) {
            return null;
        }
        return switch (className) {
            case "java/lang/ClassLoader" -> AsmHooks.instrumentMethodEntries(classfileBuffer,
                    new AsmHooks.MethodHook("defineClass",
                            "(Ljava/lang/String;[BIILjava/security/ProtectionDomain;)Ljava/lang/Class;",
                            ClassLoadingTransformer::defineClassBytesHook),
                    new AsmHooks.MethodHook("defineClass",
                            "(Ljava/lang/String;Ljava/nio/ByteBuffer;Ljava/security/ProtectionDomain;)Ljava/lang/Class;",
                            ClassLoadingTransformer::defineClassBufferHook));
            case "java/lang/invoke/MethodHandles$Lookup" -> AsmHooks.instrumentMethodEntries(classfileBuffer,
                    new AsmHooks.MethodHook("defineClass", "([B)Ljava/lang/Class;",
                            ClassLoadingTransformer::lookupDefineClassHook));
            default -> null;
        };
    }

    private static InsnList defineClassBytesHook() {
        InsnList hook = new InsnList();
        hook.add(new VarInsnNode(Opcodes.ALOAD, 0));
        hook.add(new VarInsnNode(Opcodes.ALOAD, 1));
        hook.add(new VarInsnNode(Opcodes.ALOAD, 2));
        hook.add(new VarInsnNode(Opcodes.ILOAD, 3));
        hook.add(new VarInsnNode(Opcodes.ILOAD, 4));
        hook.add(new MethodInsnNode(Opcodes.INVOKESTATIC, RECORDER, "onDefineClassBytes",
                "(Ljava/lang/ClassLoader;Ljava/lang/String;[BII)V", false));
        return hook;
    }

    private static InsnList defineClassBufferHook() {
        InsnList hook = new InsnList();
        hook.add(new VarInsnNode(Opcodes.ALOAD, 0));
        hook.add(new VarInsnNode(Opcodes.ALOAD, 1));
        hook.add(new VarInsnNode(Opcodes.ALOAD, 2));
        hook.add(new MethodInsnNode(Opcodes.INVOKESTATIC, RECORDER, "onDefineClassBuffer",
                "(Ljava/lang/ClassLoader;Ljava/lang/String;Ljava/nio/ByteBuffer;)V", false));
        return hook;
    }

    private static InsnList lookupDefineClassHook() {
        InsnList hook = new InsnList();
        hook.add(new VarInsnNode(Opcodes.ALOAD, 1));
        hook.add(new MethodInsnNode(Opcodes.INVOKESTATIC, RECORDER, "onLookupDefineClass", "([B)V", false));
        return hook;
    }
}
