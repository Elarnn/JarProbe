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
import io.github.elarnn.jarprobe.staticanalysis.fixtures.FakeDropHosts;
import io.github.elarnn.jarprobe.staticanalysis.fixtures.Fixtures;
import io.github.elarnn.jarprobe.staticanalysis.fixtures.StagedPayload;
import io.github.elarnn.jarprobe.staticanalysis.rules.DeadDropHosts.HostPattern;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Rules about where the next stage comes from. The addresses in the fixtures are fake and in the
 * configuration too; the test only compares strings and never opens a connection.
 */
class DeadDropRulesTest {

    @Test
    void configuredDropHostIsToldApartFromAnOrdinaryLink() {
        SuspiciousStringRule rule = new SuspiciousStringRule(List.of(
                HostPattern.of("^jarprobe-fake-paste\\.invalid$", RiskLevel.HIGH, "фейковый паста-сервис")));

        List<Finding> findings = rule.checkClass(Fixtures.entry(FakeDropHosts.class));

        Finding drop = byMethod(findings, "stageAddress");
        assertEquals(Category.NETWORK, drop.category());
        assertEquals(RiskLevel.HIGH, drop.risk());
        assertTrue(drop.description().contains("фейковый паста-сервис"), drop.description());
        // An ordinary link stays a low-risk note, a package name is not an address at all.
        assertEquals(RiskLevel.LOW, byMethod(findings, "ordinaryAddress").risk());
        assertEquals(2, findings.size(), findings.toString());
    }

    @Test
    void rawGithubIsADataFileUntilItsPathLooksExecutable() {
        String json = "https://raw.githubusercontent.com/user/repo/master/capes.json";
        String jar = "https://raw.githubusercontent.com/user/repo/main/stage.jar?token=1";

        assertEquals(RiskLevel.MEDIUM, DeadDropHosts.inUrl(json).riskOf(json));
        assertEquals(RiskLevel.HIGH, DeadDropHosts.inUrl(jar).riskOf(jar));
        // A paste service does not depend on the path.
        String paste = "https://dpaste.org/raw/0000";
        assertEquals(RiskLevel.HIGH, DeadDropHosts.inUrl(paste).riskOf(paste));
    }

    @Test
    void defaultPatternsKnowPasteServicesIncludingDpaste() {
        assertNotNull(DeadDropHosts.inUrl("https://dpaste.org/raw/0000"));
        assertNotNull(DeadDropHosts.inUrl("https://paste.ee/r/0000"));
        assertNotNull(DeadDropHosts.inUrl("https://pastebin.com/raw/0000"));
        assertNotNull(DeadDropHosts.inUrl("https://raw.githubusercontent.com/user/repo/main/stage.bin"));
        assertNotNull(DeadDropHosts.inUrl("https://stage.onrender.com/next"));
        // A connection of a running process gives a bare host.
        assertNotNull(DeadDropHosts.inHost("dpaste.org"));
        assertNull(DeadDropHosts.inUrl("https://maven.fabricmc.net/net/fabricmc/fabric-loader.jar"));
        // A string that looks like a package, not a host: without a scheme it is not an address.
        assertNull(DeadDropHosts.inUrl("io.github.elarnn.jarprobe.samples.paste"));
    }

    @Test
    void addressUnfoldedFromBase64IsTheWholeChain() {
        List<Finding> findings = new StagedPayloadRule().checkClass(Fixtures.entry(StagedPayload.class));

        Finding hidden = byMethod(findings, "hiddenAddress");
        assertEquals(RiskLevel.HIGH, hidden.risk());
        assertEquals(Category.NETWORK, hidden.category());
        assertEquals("Base64.getDecoder().decode()", evidence(hidden, "decode="));
        assertEquals("URL.openStream()", evidence(hidden, "request="));
        // The address assembled from a decoded piece is the same chain.
        assertEquals(RiskLevel.HIGH, byMethod(findings, "hiddenAddressPiece").risk());
    }

    @Test
    void decodingNextToARequestIsWeakerThanAChain() {
        List<Finding> findings = new StagedPayloadRule().checkClass(Fixtures.entry(StagedPayload.class));

        assertEquals(RiskLevel.MEDIUM, byMethod(findings, "decodeAndDownloadSeparately").risk());
        // A plain download and a decoding without a request are not a staged payload.
        assertEquals(3, findings.size(), findings.toString());
    }

    @Test
    void listeningOnLocalhostIsALowRiskNote() {
        List<Finding> findings = new LocalServerSocketRule().checkClass(Fixtures.entry(FakeDropHosts.class));

        assertEquals(1, findings.size(), findings.toString());
        Finding lock = findings.get(0);
        assertEquals(RiskLevel.LOW, lock.risk());
        assertEquals("singleInstanceLock", lock.methodName());
        assertEquals("127.0.0.1", evidence(lock, "address="));
    }

    @Test
    void interchangeableRpcNodesWithEthCallAreADeadDrop() {
        BlockchainDropRule rule = new BlockchainDropRule();
        rule.checkClass(strings("https://rpc.jarprobe-fake-1.invalid", "https://eth.jarprobe-fake-2.invalid"));
        rule.checkClass(strings("https://mainnet.jarprobe-fake-3.invalid", "eth_call"));

        List<Finding> findings = rule.finish();

        assertEquals(1, findings.size(), findings.toString());
        Finding drop = findings.get(0);
        assertEquals(RiskLevel.HIGH, drop.risk());
        assertEquals("3", evidence(drop, "nodes="));
        assertEquals("eth_call", evidence(drop, "methods="));
        // finish() clears what was collected: the same scanner goes on to the next jar.
        assertTrue(rule.finish().isEmpty());
    }

    @Test
    void oneNodeOrNoCallIsNotADeadDrop() {
        BlockchainDropRule single = new BlockchainDropRule();
        single.checkClass(strings("https://rpc.jarprobe-fake-1.invalid", "eth_call"));
        assertTrue(single.finish().isEmpty());

        BlockchainDropRule withoutCall = new BlockchainDropRule();
        withoutCall.checkClass(strings("https://rpc.jarprobe-fake-1.invalid", "https://eth.jarprobe-fake-2.invalid",
                "https://mainnet.jarprobe-fake-3.invalid"));
        assertTrue(withoutCall.finish().isEmpty());
    }

    /** A class whose only content is the given string constants. */
    private static ClassEntry strings(String... values) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "fixture/Strings", null, "java/lang/Object", null);
        MethodVisitor method = writer.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "values", "()V", null, null);
        method.visitCode();
        for (String value : values) {
            method.visitLdcInsn(value);
            method.visitInsn(Opcodes.POP);
        }
        method.visitInsn(Opcodes.RETURN);
        method.visitMaxs(0, 0);
        method.visitEnd();
        writer.visitEnd();

        ClassNode classNode = new ClassNode();
        new ClassReader(writer.toByteArray()).accept(classNode, ClassReader.SKIP_FRAMES);
        return new ClassEntry("fixture!/fixture/Strings.class", classNode);
    }

    private static Finding byMethod(List<Finding> findings, String method) {
        return findings.stream().filter(f -> method.equals(f.methodName())).findFirst()
                .orElseThrow(() -> new AssertionError("нет находки в методе " + method + ": " + findings));
    }

    private static String evidence(Finding finding, String prefix) {
        return finding.evidence().stream().filter(e -> e.startsWith(prefix))
                .map(e -> e.substring(prefix.length())).findFirst().orElse(null);
    }
}
