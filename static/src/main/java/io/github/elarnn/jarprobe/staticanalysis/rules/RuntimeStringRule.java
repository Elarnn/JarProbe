/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.staticanalysis.rules;

import io.github.elarnn.jarprobe.core.Category;
import io.github.elarnn.jarprobe.core.Finding;
import io.github.elarnn.jarprobe.core.Lang;
import io.github.elarnn.jarprobe.core.RiskLevel;
import io.github.elarnn.jarprobe.staticanalysis.ClassEntry;
import io.github.elarnn.jarprobe.staticanalysis.Findings;
import io.github.elarnn.jarprobe.staticanalysis.StaticRule;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * A class or method name for reflection is assembled at runtime (StringBuilder, concatenation,
 * decryption by a method call, new String(bytes)) - this hides what is actually being called.
 * A constant name is normal and is not flagged. ValueOrigin determines the origin of the value.
 */
public final class RuntimeStringRule implements StaticRule {

    private static final String STRING = "Ljava/lang/String;";
    private static final Set<String> LOOKUPS = Set.of(
            "java/lang/Class.forName",
            "java/lang/Class.getMethod",
            "java/lang/Class.getDeclaredMethod",
            "java/lang/Class.getField",
            "java/lang/Class.getDeclaredField",
            "java/lang/invoke/MethodHandles$Lookup.findClass",
            "java/lang/invoke/MethodHandles$Lookup.findStatic",
            "java/lang/invoke/MethodHandles$Lookup.findVirtual",
            "java/lang/invoke/MethodHandles$Lookup.findSpecial",
            "java/lang/invoke/MethodHandles$Lookup.findGetter",
            "java/lang/invoke/MethodHandles$Lookup.findStaticGetter",
            "java/lang/invoke/MethodHandles$Lookup.findSetter",
            "java/lang/invoke/MethodHandles$Lookup.findStaticSetter",
            "java/lang/invoke/MethodHandles$Lookup.findVarHandle",
            "java/lang/invoke/MethodHandles$Lookup.findStaticVarHandle"
    );

    @Override
    public List<Finding> checkClass(ClassEntry entry) {
        List<Finding> findings = new ArrayList<>();
        for (MethodNode method : entry.classNode().methods) {
            for (AbstractInsnNode insn : method.instructions) {
                if (!(insn instanceof MethodInsnNode call) || !isLookup(call)) {
                    continue;
                }
                int depth = depthOfNameArgument(call.desc);
                String source = depth < 0 ? null : runtimeSource(ValueOrigin.of(call, depth));
                if (source == null) {
                    continue;
                }
                String api = Findings.shortName(call.owner) + "." + call.name + "()";
                List<String> evidence = new ArrayList<>();
                evidence.add("api=" + Type.getObjectType(call.owner).getClassName() + "." + call.name);
                evidence.add("nameSource=" + source);
                Findings.addLine(evidence, insn);
                findings.add(Findings.inClass(Category.OBFUSCATION, RiskLevel.MEDIUM, entry, method,
                        Lang.t("The name for " + api + " is built at runtime (" + source
                                        + ") - this is how the called class or method is hidden",
                                "Имя для " + api + " собирается в рантайме (" + source
                                        + ") — так скрывают, какой класс или метод вызывается"), evidence));
            }
        }
        return findings;
    }

    private static boolean isLookup(MethodInsnNode call) {
        if (LOOKUPS.contains(call.owner + "." + call.name)) {
            return true;
        }
        // loadClass is also called on ClassLoader subclasses - recognized by signature.
        return "loadClass".equals(call.name) && call.desc.startsWith("(" + STRING)
                && call.desc.endsWith(")Ljava/lang/Class;");
    }

    /** Depth on the stack of the first string argument (the name) before the call; -1 if there is no string. */
    private static int depthOfNameArgument(String descriptor) {
        Type[] arguments = Type.getArgumentTypes(descriptor);
        for (int i = 0; i < arguments.length; i++) {
            if (STRING.equals(arguments[i].getDescriptor())) {
                int depth = 0;
                for (int j = i + 1; j < arguments.length; j++) {
                    depth += arguments[j].getSize();
                }
                return depth;
            }
        }
        return -1;
    }

    /** How the string was obtained, if at runtime; null - a constant or the origin cannot be established. */
    private static String runtimeSource(AbstractInsnNode origin) {
        if (origin == null || origin instanceof LdcInsnNode) {
            return null;
        }
        if (origin instanceof InvokeDynamicInsnNode indy) {
            return "java/lang/invoke/StringConcatFactory".equals(indy.bsm.getOwner())
                    ? Lang.t("string concatenation", "конкатенация строк") : "invokedynamic " + indy.name;
        }
        if (origin instanceof MethodInsnNode call && call.desc.endsWith(")" + STRING)) {
            return Lang.t("the result of ", "результат ") + Findings.shortName(call.owner) + "." + call.name + "()";
        }
        if (origin instanceof TypeInsnNode type && type.getOpcode() == Opcodes.NEW
                && "java/lang/String".equals(type.desc)) {
            return "new String(…)";
        }
        if (origin.getOpcode() == Opcodes.AALOAD) {
            return Lang.t("an element of a string array", "элемент массива строк");
        }
        return null;
    }
}
