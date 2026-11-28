/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.staticanalysis;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * Synthetic classes for the broken-bytecode tests: a valid class with two telling strings and ways to
 * corrupt it the same way malware does - a wrong constant pool index and a broken header.
 * Nothing here is ever executed or loaded: the tests only read the bytes.
 */
final class BrokenClasses {

    /** Localhost, as every synthetic sample in this project. */
    static final String URL = "http://localhost:8080/jarprobe-fake-drop";
    /** A fake path that only matches a SensitivePathRule pattern; no such file is opened anywhere. */
    static final String SENSITIVE_PATH = "C:\\fake-home\\.minecraft\\launcher_accounts.json";

    private BrokenClasses() {
    }

    static byte[] valid() {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "broken/Payload", null, "java/lang/Object", null);
        MethodVisitor method = writer.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "send", "()V", null, null);
        method.visitCode();
        method.visitLdcInsn(URL);
        method.visitInsn(Opcodes.POP);
        method.visitLdcInsn(SENSITIVE_PATH);
        method.visitInsn(Opcodes.POP);
        method.visitInsn(Opcodes.RETURN);
        method.visitMaxs(1, 0);
        method.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    /**
     * this_class points outside the pool. The pool itself stays intact, so a tolerant reader gets every
     * string, while ASM fails the moment it resolves the class name.
     */
    static byte[] withBrokenPoolIndex() {
        byte[] content = valid();
        // ClassReader.header is the offset of access_flags, so this_class is right after it.
        int thisClass = new ClassReader(content).header + 2;
        content[thisClass] = (byte) 0xFF;
        content[thisClass + 1] = (byte) 0xFF;
        return content;
    }

    /** constant_pool_count in the header promises far more entries than the file holds. */
    static byte[] withBrokenHeader() {
        byte[] content = valid();
        content[8] = 0x7F;
        content[9] = (byte) 0xFF;
        return content;
    }

    /** The first pool entry carries a tag that does not exist: the pool cannot be walked at all. */
    static byte[] withUnknownPoolTag() {
        byte[] content = valid();
        content[10] = 0;
        return content;
    }
}
