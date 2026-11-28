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
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.MethodNode;

import java.util.function.Supplier;

/**
 * Common logic for inserting a hook call at the start of a method. Used by all agent transformers.
 */
final class AsmHooks {

    private AsmHooks() {
    }

    record MethodHook(String methodName, String methodDescriptor, Supplier<InsnList> hookSupplier) {
    }

    static byte[] instrumentMethodEntries(byte[] classBytes, MethodHook... hooks) {
        ClassReader reader = new ClassReader(classBytes);
        ClassNode classNode = new ClassNode();
        reader.accept(classNode, 0);

        boolean changed = false;
        for (MethodNode method : classNode.methods) {
            for (MethodHook hook : hooks) {
                if (method.name.equals(hook.methodName())
                        && method.desc.equals(hook.methodDescriptor())
                        && (method.access & Opcodes.ACC_ABSTRACT) == 0) {
                    method.instructions.insert(hook.hookSupplier().get());
                    changed = true;
                }
            }
        }
        if (!changed) {
            return null;
        }

        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES);
        classNode.accept(writer);
        return writer.toByteArray();
    }
}
