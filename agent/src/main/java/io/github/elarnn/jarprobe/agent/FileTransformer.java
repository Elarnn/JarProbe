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
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.VarInsnNode;

import java.lang.instrument.ClassFileTransformer;
import java.security.ProtectionDomain;

/**
 * Instruments file opening:
 * - FileInputStream / FileOutputStream / RandomAccessFile - the private open(...) method
 *   that all their constructors go through;
 * - java.nio.file.Files - newInputStream, newOutputStream, newByteChannel. Files.readAllBytes/readString
 *   (newByteChannel) and Files.write/writeString (newOutputStream) go through them as well.
 */
public final class FileTransformer implements ClassFileTransformer {

    private static final String RECORDER = "io/github/elarnn/jarprobe/agent/boot/Recorder";

    @Override
    public byte[] transform(ClassLoader loader, String className, Class<?> classBeingRedefined,
                             ProtectionDomain protectionDomain, byte[] classfileBuffer) {
        if (className == null) {
            return null;
        }
        return switch (className) {
            case "java/io/FileInputStream" -> AsmHooks.instrumentMethodEntries(classfileBuffer,
                    new AsmHooks.MethodHook("open", "(Ljava/lang/String;)V", () -> streamOpenHook("READ")));
            case "java/io/FileOutputStream" -> AsmHooks.instrumentMethodEntries(classfileBuffer,
                    new AsmHooks.MethodHook("open", "(Ljava/lang/String;Z)V", () -> streamOpenHook("WRITE")));
            case "java/io/RandomAccessFile" -> AsmHooks.instrumentMethodEntries(classfileBuffer,
                    new AsmHooks.MethodHook("open", "(Ljava/lang/String;I)V", FileTransformer::randomAccessOpenHook));
            case "java/nio/file/Files" -> AsmHooks.instrumentMethodEntries(classfileBuffer,
                    new AsmHooks.MethodHook("newInputStream",
                            "(Ljava/nio/file/Path;[Ljava/nio/file/OpenOption;)Ljava/io/InputStream;",
                            () -> nioOpenHook("READ")),
                    new AsmHooks.MethodHook("newOutputStream",
                            "(Ljava/nio/file/Path;[Ljava/nio/file/OpenOption;)Ljava/io/OutputStream;",
                            () -> nioOpenHook("WRITE")),
                    new AsmHooks.MethodHook("newByteChannel",
                            "(Ljava/nio/file/Path;[Ljava/nio/file/OpenOption;)Ljava/nio/channels/SeekableByteChannel;",
                            FileTransformer::channelHook));
            default -> null;
        };
    }

    private static InsnList streamOpenHook(String mode) {
        InsnList hook = new InsnList();
        hook.add(new VarInsnNode(Opcodes.ALOAD, 1));
        hook.add(new LdcInsnNode(mode));
        hook.add(new MethodInsnNode(Opcodes.INVOKESTATIC, RECORDER, "onFileOpen",
                "(Ljava/lang/String;Ljava/lang/String;)V", false));
        return hook;
    }

    private static InsnList randomAccessOpenHook() {
        InsnList hook = new InsnList();
        hook.add(new VarInsnNode(Opcodes.ALOAD, 1));
        hook.add(new VarInsnNode(Opcodes.ILOAD, 2));
        hook.add(new MethodInsnNode(Opcodes.INVOKESTATIC, RECORDER, "onRandomAccessFileOpen",
                "(Ljava/lang/String;I)V", false));
        return hook;
    }

    private static InsnList channelHook() {
        InsnList hook = new InsnList();
        hook.add(new VarInsnNode(Opcodes.ALOAD, 0));
        hook.add(new VarInsnNode(Opcodes.ALOAD, 1));
        hook.add(new MethodInsnNode(Opcodes.INVOKESTATIC, RECORDER, "onChannelOpen",
                "(Ljava/nio/file/Path;[Ljava/nio/file/OpenOption;)V", false));
        return hook;
    }

    private static InsnList nioOpenHook(String mode) {
        InsnList hook = new InsnList();
        hook.add(new VarInsnNode(Opcodes.ALOAD, 0));
        hook.add(new LdcInsnNode(mode));
        hook.add(new MethodInsnNode(Opcodes.INVOKESTATIC, RECORDER, "onFileOpenNio",
                "(Ljava/nio/file/Path;Ljava/lang/String;)V", false));
        return hook;
    }
}
