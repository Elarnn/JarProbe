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
 * Instruments the points where network connections are established in JDK classes:
 * java.net.Socket.connect and sun.nio.ch.SocketChannelImpl.connect.
 */
public final class NetworkTransformer implements ClassFileTransformer {

    private static final String RECORDER = "io/github/elarnn/jarprobe/agent/boot/Recorder";

    @Override
    public byte[] transform(ClassLoader loader, String className, Class<?> classBeingRedefined,
                             ProtectionDomain protectionDomain, byte[] classfileBuffer) {
        if (className == null) {
            return null;
        }
        return switch (className) {
            case "java/net/Socket" -> AsmHooks.instrumentMethodEntries(classfileBuffer,
                    new AsmHooks.MethodHook("connect", "(Ljava/net/SocketAddress;I)V", NetworkTransformer::connectHook));
            case "sun/nio/ch/SocketChannelImpl" -> AsmHooks.instrumentMethodEntries(classfileBuffer,
                    new AsmHooks.MethodHook("connect", "(Ljava/net/SocketAddress;)Z", NetworkTransformer::connectHook));
            default -> null;
        };
    }

    private static InsnList connectHook() {
        InsnList hook = new InsnList();
        hook.add(new VarInsnNode(Opcodes.ALOAD, 0));
        hook.add(new VarInsnNode(Opcodes.ALOAD, 1));
        hook.add(new MethodInsnNode(Opcodes.INVOKESTATIC, RECORDER, "onConnect",
                "(Ljava/lang/Object;Ljava/net/SocketAddress;)V", false));
        return hook;
    }
}
