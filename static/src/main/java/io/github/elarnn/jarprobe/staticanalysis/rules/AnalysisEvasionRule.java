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
import io.github.elarnn.jarprobe.staticanalysis.ClassStrings;
import io.github.elarnn.jarprobe.staticanalysis.ClassStrings.StringConstant;
import io.github.elarnn.jarprobe.staticanalysis.Findings;
import io.github.elarnn.jarprobe.staticanalysis.StaticRule;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Virtual machine and analysis tool checks (stage 13): names of virtual machines and analyzers
 * (vmware, vbox, qemu, wireshark, ...) next to code that reads system properties or lists/starts processes
 * (tasklist, ProcessBuilder, Runtime.exec). Such code usually exits when it sees a match.
 *
 * Markers in the same method as the "context" call are the strong signal; the blacklist is often kept in a static field
 * or a constant array, so markers elsewhere in the class count too, but then at least two different ones are required.
 */
public final class AnalysisEvasionRule implements StaticRule {

    /** "xen" is a common substring (xenon, Xenophon), so it must stand apart from letters. */
    private static final Pattern MARKERS = Pattern.compile(
            "vmware|virtualbox|vbox|qemu|parallels|wireshark|tcpview|http\\s?debugger|(?<![a-z])xen(?![a-z])",
            Pattern.CASE_INSENSITIVE);

    @Override
    public List<Finding> checkClass(ClassEntry entry) {
        List<StringConstant> strings = ClassStrings.of(entry.classNode());
        Set<String> classMarkers = new TreeSet<>();
        for (StringConstant constant : strings) {
            classMarkers.addAll(markersIn(constant.value()));
        }
        if (classMarkers.isEmpty()) {
            return List.of();
        }
        List<Finding> findings = new ArrayList<>();
        for (MethodNode method : entry.classNode().methods) {
            Set<String> methodMarkers = new TreeSet<>();
            for (StringConstant constant : strings) {
                if (constant.method() == method) {
                    methodMarkers.addAll(markersIn(constant.value()));
                }
            }
            AbstractInsnNode contextInsn = null;
            String context = null;
            for (AbstractInsnNode insn : method.instructions) {
                String found = contextOf(insn);
                if (found != null) {
                    contextInsn = insn;
                    context = found;
                    break;
                }
            }
            if (context == null) {
                continue;
            }
            boolean local = !methodMarkers.isEmpty();
            if (!local && classMarkers.size() < 2) {
                continue;
            }
            Set<String> markers = local ? methodMarkers : classMarkers;
            List<String> evidence = new ArrayList<>();
            evidence.add("markers=" + String.join(", ", markers));
            evidence.add("near=" + context);
            evidence.add("scope=" + (local ? "method" : "class"));
            Findings.addLine(evidence, contextInsn);
            findings.add(Findings.inClass(Category.ANALYSIS_EVASION, RiskLevel.MEDIUM, entry, method,
                    Lang.t("Check for a virtual machine or analysis tools: " + String.join(", ", markers)
                                    + " next to " + context + " - such code may exit when it sees a VM or an analyzer",
                            "Проверка виртуальной машины или инструментов анализа: " + String.join(", ", markers)
                                    + " рядом с " + context
                                    + " — такой код может завершаться, увидев виртуалку или анализатор"),
                    evidence));
        }
        return findings;
    }

    static Set<String> markersIn(String value) {
        Set<String> found = new TreeSet<>();
        Matcher matcher = MARKERS.matcher(value);
        while (matcher.find()) {
            found.add(matcher.group().toLowerCase(Locale.ROOT).replaceAll("\\s", ""));
        }
        return found;
    }

    /** What makes the method an environment probe: a property read or a process listing/start; null - nothing of the kind. */
    private static String contextOf(AbstractInsnNode insn) {
        if (insn instanceof MethodInsnNode call) {
            String api = call.owner + "." + call.name;
            switch (api) {
                case "java/lang/System.getProperty", "java/lang/System.getProperties",
                     "java/util/Properties.getProperty" -> {
                    return Findings.shortName(call.owner) + "." + call.name + "()";
                }
                case "java/lang/ProcessBuilder.<init>", "java/lang/ProcessBuilder.start" -> {
                    return "ProcessBuilder";
                }
                case "java/lang/Runtime.exec" -> {
                    return "Runtime.exec()";
                }
                default -> {
                    return null;
                }
            }
        }
        if (insn instanceof org.objectweb.asm.tree.LdcInsnNode ldc && ldc.cst instanceof String value
                && value.toLowerCase(Locale.ROOT).contains("tasklist")) {
            return "tasklist";
        }
        return null;
    }
}
