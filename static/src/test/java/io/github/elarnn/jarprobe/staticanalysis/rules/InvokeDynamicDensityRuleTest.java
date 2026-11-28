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
import io.github.elarnn.jarprobe.core.RiskLevel;
import io.github.elarnn.jarprobe.staticanalysis.ClassEntry;
import io.github.elarnn.jarprobe.staticanalysis.fixtures.Fixtures;
import io.github.elarnn.jarprobe.staticanalysis.fixtures.MethodReferences;
import io.github.elarnn.jarprobe.staticanalysis.fixtures.Vector3;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Handle;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Dynamic linking density: an obfuscated call table must be told apart from ordinary lambdas. */
class InvokeDynamicDensityRuleTest {

    private static final String BOOTSTRAP_DESCRIPTOR = "(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/String;"
            + "Ljava/lang/invoke/MethodType;)Ljava/lang/invoke/CallSite;";
    private static final Handle CUSTOM = new Handle(Opcodes.H_INVOKESTATIC, "obf/Boot", "link",
            BOOTSTRAP_DESCRIPTOR, false);
    private static final Handle LAMBDA = new Handle(Opcodes.H_INVOKESTATIC, "java/lang/invoke/LambdaMetafactory",
            "metafactory", BOOTSTRAP_DESCRIPTOR, false);

    private final InvokeDynamicDensityRule rule = new InvokeDynamicDensityRule();

    @Test
    void customBootstrapMethodIsHighRisk() {
        List<Finding> findings = rule.checkClass(generated(CUSTOM, 10, 5));

        assertEquals(1, findings.size(), findings.toString());
        Finding finding = findings.get(0);
        assertEquals(Category.OBFUSCATION, finding.category());
        assertEquals(RiskLevel.HIGH, finding.risk());
        assertTrue(finding.evidence().contains("indyCustom=10"), finding.evidence().toString());
        assertTrue(finding.evidence().contains("bootstraps=Boot.link"), finding.evidence().toString());
    }

    @Test
    void fewCallsThroughACustomBootstrapAreNotEnough() {
        assertTrue(rule.checkClass(generated(CUSTOM, 3, 20)).isEmpty());
    }

    @Test
    void classMadeAlmostEntirelyOfLambdaCallSitesIsMediumRisk() {
        List<Finding> findings = rule.checkClass(generated(LAMBDA, 40, 10));

        assertEquals(1, findings.size(), findings.toString());
        assertEquals(RiskLevel.MEDIUM, findings.get(0).risk());
        assertTrue(findings.get(0).evidence().contains("indyStandard=40"), findings.get(0).evidence().toString());
    }

    @Test
    void manyLambdasAmongOrdinaryCallsAreNotFlagged() {
        assertTrue(rule.checkClass(generated(LAMBDA, 40, 100)).isEmpty());
    }

    @Test
    void ordinaryCompiledClassesAreNotFlagged() {
        assertTrue(rule.checkClass(Fixtures.entry(MethodReferences.class)).isEmpty());
        assertTrue(rule.checkClass(Fixtures.entry(Vector3.class)).isEmpty());
    }

    /** A class of invokedynamic call sites through the given bootstrap method plus ordinary static calls. */
    private static ClassEntry generated(Handle bootstrap, int callSites, int plainCalls) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "fixture/Indy", null, "java/lang/Object", null);
        MethodVisitor method = writer.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "run", "()V", null, null);
        method.visitCode();
        for (int i = 0; i < callSites; i++) {
            method.visitInvokeDynamicInsn("call" + i, "()V", bootstrap);
        }
        for (int i = 0; i < plainCalls; i++) {
            method.visitMethodInsn(Opcodes.INVOKESTATIC, "fixture/Helper", "step" + i, "()V", false);
        }
        method.visitInsn(Opcodes.RETURN);
        method.visitMaxs(0, 0);
        method.visitEnd();
        writer.visitEnd();

        ClassNode classNode = new ClassNode();
        new ClassReader(writer.toByteArray()).accept(classNode, ClassReader.SKIP_FRAMES);
        return new ClassEntry("fixture!/fixture/Indy.class", classNode);
    }
}
