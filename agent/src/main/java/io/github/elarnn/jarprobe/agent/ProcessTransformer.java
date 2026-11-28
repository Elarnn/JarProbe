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
 * Instruments ProcessBuilder.start(). Runtime.exec(...) in all its overloads
 * creates a ProcessBuilder internally and calls start(), so a separate hook for
 * Runtime is not needed - one hook covers both API entry points.
 */
public final class ProcessTransformer implements ClassFileTransformer {

    private static final String RECORDER = "io/github/elarnn/jarprobe/agent/boot/Recorder";

    @Override
    public byte[] transform(ClassLoader loader, String className, Class<?> classBeingRedefined,
                             ProtectionDomain protectionDomain, byte[] classfileBuffer) {
        if (!"java/lang/ProcessBuilder".equals(className)) {
            return null;
        }
        return AsmHooks.instrumentMethodEntries(classfileBuffer,
                new AsmHooks.MethodHook("start", "()Ljava/lang/Process;", ProcessTransformer::startHook));
    }

    private static InsnList startHook() {
        InsnList hook = new InsnList();
        hook.add(new VarInsnNode(Opcodes.ALOAD, 0));
        hook.add(new MethodInsnNode(Opcodes.INVOKESTATIC, RECORDER, "onProcessStart",
                "(Ljava/lang/ProcessBuilder;)V", false));
        return hook;
    }
}
