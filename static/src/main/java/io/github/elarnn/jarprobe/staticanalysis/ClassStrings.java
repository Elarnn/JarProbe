/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.staticanalysis;

import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodNode;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * String constants of a class: LDC in methods, string concatenation templates (invokedynamic
 * StringConcatFactory - how "https://..." + token is compiled) and values of static final fields.
 */
public final class ClassStrings {

    private static final String STRING_CONCAT_FACTORY = "java/lang/invoke/StringConcatFactory";

    /**
     * @param method the method where the string occurs; null for a field value
     * @param insn   the instruction with the string; null for a field value
     */
    public record StringConstant(MethodNode method, AbstractInsnNode insn, String value) {
    }

    private ClassStrings() {
    }

    public static List<StringConstant> of(ClassNode classNode) {
        List<StringConstant> result = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (MethodNode method : classNode.methods) {
            for (AbstractInsnNode insn : method.instructions) {
                if (insn instanceof LdcInsnNode ldc && ldc.cst instanceof String value) {
                    result.add(new StringConstant(method, insn, value));
                    seen.add(value);
                } else if (insn instanceof InvokeDynamicInsnNode indy
                        && STRING_CONCAT_FACTORY.equals(indy.bsm.getOwner())) {
                    for (Object arg : indy.bsmArgs) {
                        if (arg instanceof String recipe) {
                            // \u0001 in the recipe is the place where an argument is substituted.
                            String value = recipe.replace("\u0001", "{}");
                            result.add(new StringConstant(method, insn, value));
                            seen.add(value);
                        }
                    }
                }
            }
        }
        // javac inlines static final constants straight into the code; we add the field only if the string did not occur in the code.
        for (FieldNode field : classNode.fields) {
            if (field.value instanceof String value && seen.add(value)) {
                result.add(new StringConstant(null, null, value));
            }
        }
        return result;
    }
}
