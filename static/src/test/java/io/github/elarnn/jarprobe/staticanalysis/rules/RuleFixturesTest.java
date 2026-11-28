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
import io.github.elarnn.jarprobe.staticanalysis.fixtures.EncodedStrings;
import io.github.elarnn.jarprobe.staticanalysis.fixtures.Fixtures;
import io.github.elarnn.jarprobe.staticanalysis.fixtures.ForgeEventBusSubscriber;
import io.github.elarnn.jarprobe.staticanalysis.fixtures.ForgeMod;
import io.github.elarnn.jarprobe.staticanalysis.fixtures.MethodReferences;
import io.github.elarnn.jarprobe.staticanalysis.fixtures.ReflectionNames;
import io.github.elarnn.jarprobe.staticanalysis.fixtures.PlainEnvironment;
import io.github.elarnn.jarprobe.staticanalysis.fixtures.Vector3;
import io.github.elarnn.jarprobe.staticanalysis.fixtures.VmChecks;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodNode;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Rules on fixture classes: real javac bytecode, including cases the rule must not flag. */
class RuleFixturesTest {

    @Test
    void runtimeStringRuleDistinguishesConstantFromRuntimeNames() {
        List<Finding> findings = new RuntimeStringRule().checkClass(Fixtures.entry(ReflectionNames.class));

        Map<String, String> sourceByMethod = findings.stream().collect(Collectors.toMap(
                Finding::methodName, f -> evidence(f, "nameSource=")));
        assertEquals(Map.of(
                "builderName", "результат StringBuilder.toString()",
                "concatenatedName", "конкатенация строк",
                "decodedName", "new String(…)",
                "decryptedMethod", "результат ReflectionNames.decrypt()"), sourceByMethod);
    }

    @Test
    void base64RuleDecodesHiddenUrlAndIgnoresLongClassNames() {
        List<Finding> findings = new Base64BlobRule().checkClass(Fixtures.entry(EncodedStrings.class));

        assertEquals(1, findings.size(), findings.toString());
        Finding encoded = findings.get(0);
        assertEquals("encodedUrl", encoded.methodName());
        assertEquals(RiskLevel.HIGH, encoded.risk());
        assertEquals("текст со ссылкой", evidence(encoded, "content="));
        assertTrue(evidence(encoded, "preview=").startsWith("http://localhost:8080/jarprobe-fake-exfil"));
    }

    @Test
    void obfuscatedNamesRuleIgnoresOrdinaryShortNames() {
        assertTrue(new ObfuscatedNamesRule().checkClass(Fixtures.entry(Vector3.class)).isEmpty());
    }

    @Test
    void obfuscatedNamesRuleFlagsNamesJavacCannotProduce() {
        ClassNode classNode = new ClassNode();
        classNode.name = "fixture/Payload";
        classNode.methods.add(new MethodNode(Opcodes.ACC_PUBLIC, "if", "()V", null, null));
        classNode.methods.add(new MethodNode(Opcodes.ACC_PUBLIC, "​run", "()V", null, null));
        classNode.methods.add(new MethodNode(Opcodes.ACC_PUBLIC, "process", "()V", null, null));

        List<Finding> findings = new ObfuscatedNamesRule().checkClass(new ClassEntry("fixture!/Payload.class", classNode));

        assertEquals(1, findings.size(), findings.toString());
        assertEquals(RiskLevel.MEDIUM, findings.get(0).risk());
        assertEquals("if, \\u200Brun", evidence(findings.get(0), "names="));
    }

    @Test
    void obfuscatedNamesRuleAcceptsKotlinInlineClassMangling() {
        ClassNode kotlin = new ClassNode();
        kotlin.name = "fixture/Module";
        kotlin.visibleAnnotations = new java.util.ArrayList<>();
        kotlin.visibleAnnotations.add(new org.objectweb.asm.tree.AnnotationNode("Lkotlin/Metadata;"));
        kotlin.methods.add(new MethodNode(Opcodes.ACC_PUBLIC, "setColor-3pm2K6s", "()V", null, null));
        kotlin.methods.add(new MethodNode(Opcodes.ACC_PUBLIC, "getSize-impl", "()V", null, null));

        assertTrue(new ObfuscatedNamesRule().checkClass(new ClassEntry("fixture!/Module.class", kotlin)).isEmpty());

        // The same names in a class that is not Kotlin are still names javac cannot produce.
        ClassNode plain = new ClassNode();
        plain.name = "fixture/Module";
        plain.methods.addAll(kotlin.methods);
        assertEquals(1, new ObfuscatedNamesRule().checkClass(new ClassEntry("fixture!/Module.class", plain)).size());
    }

    @Test
    void dangerousApiRuleSeesMethodReferences() {
        List<Finding> findings = new DangerousApiCallRule().checkClass(Fixtures.entry(MethodReferences.class));

        assertEquals(1, findings.size(), findings.toString());
        Finding reference = findings.get(0);
        assertEquals(Category.PROCESS, reference.category());
        assertEquals("launcher", reference.methodName());
        assertTrue(reference.description().startsWith("Ссылка на Runtime.exec()"), reference.description());
    }

    @Test
    void forgeEntryPointRuleFindsModClassAndEventHandler() {
        List<Finding> findings = new ForgeEntryPointRule().checkClass(Fixtures.entry(ForgeMod.class));

        assertEquals(2, findings.size(), findings.toString());
        Finding modClass = findings.stream().filter(f -> f.methodName() == null).findFirst().orElseThrow();
        assertTrue(modClass.description().contains("Главный класс мода"), modClass.description());
        assertEquals("Lnet/minecraftforge/fml/common/Mod;", evidence(modClass, "annotation="));

        Finding handler = findings.stream().filter(f -> "onServerStarting".equals(f.methodName())).findFirst().orElseThrow();
        assertTrue(handler.description().contains("Метод-обработчик события"), handler.description());
    }

    @Test
    void forgeEntryPointRuleFindsEventBusSubscriberClass() {
        List<Finding> findings = new ForgeEntryPointRule().checkClass(Fixtures.entry(ForgeEventBusSubscriber.class));

        assertEquals(1, findings.size(), findings.toString());
        assertTrue(findings.get(0).description().contains("шину событий целиком"), findings.get(0).description());
    }

    @Test
    void forgeEntryPointRuleIgnoresPlainClasses() {
        assertTrue(new ForgeEntryPointRule().checkClass(Fixtures.entry(Vector3.class)).isEmpty());
    }

    @Test
    void analysisEvasionRuleFindsMarkersNextToPropertyReadsAndProcessCalls() {
        List<Finding> findings = new AnalysisEvasionRule().checkClass(Fixtures.entry(VmChecks.class));

        Map<String, Finding> byMethod = findings.stream().collect(Collectors.toMap(Finding::methodName, f -> f));
        assertEquals(java.util.Set.of("osLooksLikeVm", "vendorInBlacklist", "analyzerRunning", "javaVersion"),
                byMethod.keySet(), findings.toString());
        byMethod.values().forEach(f -> {
            assertEquals(Category.ANALYSIS_EVASION, f.category());
            assertEquals(RiskLevel.MEDIUM, f.risk());
        });

        Finding os = byMethod.get("osLooksLikeVm");
        assertEquals("virtualbox, xen", evidence(os, "markers="));
        assertEquals("System.getProperty()", evidence(os, "near="));
        assertEquals("method", evidence(os, "scope="));

        Finding vendor = byMethod.get("vendorInBlacklist");
        assertEquals("class", evidence(vendor, "scope="));
        assertTrue(evidence(vendor, "markers=").contains("vmware"), vendor.toString());

        Finding process = byMethod.get("analyzerRunning");
        assertEquals("wireshark", evidence(process, "markers="));
        assertEquals("tasklist", evidence(process, "near="));
        assertEquals("method", evidence(process, "scope="));
    }

    @Test
    void analysisEvasionRuleIgnoresOrdinaryPropertyReads() {
        assertTrue(new AnalysisEvasionRule().checkClass(Fixtures.entry(PlainEnvironment.class)).isEmpty());
        assertTrue(new AnalysisEvasionRule().checkClass(Fixtures.entry(Vector3.class)).isEmpty());
    }

    private static String evidence(Finding finding, String prefix) {
        return finding.evidence().stream()
                .filter(e -> e.startsWith(prefix))
                .map(e -> e.substring(prefix.length()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("нет " + prefix + " в " + finding));
    }
}
