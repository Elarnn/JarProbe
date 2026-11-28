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
import org.objectweb.asm.Handle;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Density of dynamic linking in one class. An obfuscator replaces ordinary calls with invokedynamic
 * through its own bootstrap method or with MethodHandle lookups: the call target disappears from the
 * bytecode and the usual rules see nothing. Lambdas, method references and string concatenation also
 * compile to invokedynamic, so the standard bootstrap methods are counted apart and need a much
 * higher density before anything is reported.
 */
public final class InvokeDynamicDensityRule implements StaticRule {

    private static final String LAMBDA_METAFACTORY = "java/lang/invoke/LambdaMetafactory";
    private static final String STRING_CONCAT_FACTORY = "java/lang/invoke/StringConcatFactory";
    private static final String INVOKE_PACKAGE = "java/lang/invoke/MethodHandle";

    /** A couple of calls through a custom bootstrap is a framework; this many is a hidden call table. */
    private static final int CUSTOM_BOOTSTRAP_LIMIT = 8;
    private static final int STANDARD_LIMIT = 40;
    private static final int LISTED_BOOTSTRAPS = 3;

    @Override
    public List<Finding> checkClass(ClassEntry entry) {
        int custom = 0;
        int standard = 0;
        int handles = 0;
        int calls = 0;
        Set<String> bootstraps = new LinkedHashSet<>();

        for (MethodNode method : entry.classNode().methods) {
            for (AbstractInsnNode insn : method.instructions) {
                if (insn instanceof InvokeDynamicInsnNode indy) {
                    calls++;
                    String owner = indy.bsm.getOwner();
                    if (LAMBDA_METAFACTORY.equals(owner) || STRING_CONCAT_FACTORY.equals(owner)) {
                        standard++;
                    } else {
                        custom++;
                        bootstraps.add(Findings.shortName(owner) + "." + indy.bsm.getName());
                    }
                } else if (insn instanceof MethodInsnNode call) {
                    calls++;
                    if (call.owner.startsWith(INVOKE_PACKAGE)) {
                        handles++;
                    }
                } else if (insn instanceof LdcInsnNode ldc && ldc.cst instanceof Handle) {
                    // A method handle as a constant: the call is prepared without naming it in the code.
                    handles++;
                }
            }
        }

        if (custom >= CUSTOM_BOOTSTRAP_LIMIT) {
            return List.of(finding(entry, RiskLevel.HIGH, Lang.t("Calls are hidden behind invokedynamic with a non-standard "
                                    + "bootstrap method (" + custom + " of " + calls + " calls) - this is how obfuscators work",
                            "Вызовы спрятаны за invokedynamic с нестандартным "
                                    + "bootstrap-методом (" + custom + " из " + calls + " вызовов) — так работают обфускаторы"),
                    custom, standard, handles, calls, bootstraps));
        }
        int dynamic = standard + handles;
        // More than half of all calls are linked at runtime, and there are many of them: not an occasional lambda.
        if (dynamic >= STANDARD_LIMIT && dynamic * 2 >= calls) {
            return List.of(finding(entry, RiskLevel.MEDIUM, Lang.t("A high density of invokedynamic and MethodHandle ("
                                    + dynamic + " of " + calls + " calls) - the call targets are known only at runtime",
                            "Высокая плотность invokedynamic и MethodHandle ("
                                    + dynamic + " из " + calls + " вызовов) — цели вызовов определяются только в рантайме"),
                    custom, standard, handles, calls, bootstraps));
        }
        return List.of();
    }

    private static Finding finding(ClassEntry entry, RiskLevel risk, String description, int custom, int standard,
                                   int handles, int calls, Set<String> bootstraps) {
        List<String> evidence = new ArrayList<>();
        evidence.add("indyCustom=" + custom);
        evidence.add("indyStandard=" + standard);
        evidence.add("methodHandles=" + handles);
        evidence.add("calls=" + calls);
        if (!bootstraps.isEmpty()) {
            evidence.add("bootstraps=" + String.join(", ", bootstraps.stream().limit(LISTED_BOOTSTRAPS).toList())
                    + (bootstraps.size() > LISTED_BOOTSTRAPS ? Lang.t(" and ", " и ещё ") + (bootstraps.size() - LISTED_BOOTSTRAPS) : ""));
        }
        return Findings.inClass(Category.OBFUSCATION, risk, entry, null, description, evidence);
    }
}
