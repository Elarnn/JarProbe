/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.staticanalysis;

import io.github.elarnn.jarprobe.core.Category;
import io.github.elarnn.jarprobe.core.Finding;
import io.github.elarnn.jarprobe.core.RiskLevel;
import io.github.elarnn.jarprobe.core.Source;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.LineNumberNode;
import org.objectweb.asm.tree.MethodNode;

import java.util.ArrayList;
import java.util.List;

/** Shared rule helpers: creating static findings and the position of an instruction in the source. */
public final class Findings {

    private Findings() {
    }

    /** Binary class name with dots - in the same form as in dynamic findings. */
    public static String className(ClassNode classNode) {
        return Type.getObjectType(classNode.name).getClassName();
    }

    /** Short name for descriptions: java/lang/invoke/MethodHandles$Lookup -> MethodHandles.Lookup. */
    public static String shortName(String internalName) {
        return internalName.substring(internalName.lastIndexOf('/') + 1).replace('$', '.');
    }

    public static Finding inClass(Category category, RiskLevel risk, ClassEntry entry, MethodNode method,
                                  String description, List<String> evidence) {
        List<String> all = new ArrayList<>(evidence);
        all.add("location=" + entry.location());
        return new Finding(Source.STATIC, category, risk, className(entry.classNode()),
                method == null ? null : method.name, description, all);
    }

    public static Finding inResource(Category category, RiskLevel risk, ResourceEntry entry,
                                     String description, List<String> evidence) {
        List<String> all = new ArrayList<>(evidence);
        all.add("location=" + entry.location());
        return new Finding(Source.STATIC, category, risk, null, null, description, all);
    }

    /** A finding in a class whose bytecode could not be parsed: the class and method names are unknown. */
    public static Finding inBrokenClass(Category category, RiskLevel risk, BrokenClassEntry entry,
                                        String description, List<String> evidence) {
        List<String> all = new ArrayList<>(evidence);
        all.add("location=" + entry.location());
        return new Finding(Source.STATIC, category, risk, null, null, description, all);
    }

    /** Adds line=N if the class has line-number debug information. */
    public static void addLine(List<String> evidence, AbstractInsnNode insn) {
        for (AbstractInsnNode node = insn; node != null; node = node.getPrevious()) {
            if (node instanceof LineNumberNode lineNumber) {
                evidence.add("line=" + lineNumber.line);
                return;
            }
        }
    }
}
