/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.staticanalysis.rules;

import io.github.elarnn.jarprobe.staticanalysis.ClassEntry;
import io.github.elarnn.jarprobe.staticanalysis.ResourceEntry;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.tree.*;
import java.nio.charset.StandardCharsets;
import static org.junit.jupiter.api.Assertions.*;

class ModIntegrityRuleTest {
    private final ModIntegrityRule rule = new ModIntegrityRule();

    private void sample(String name, String... facts) {
        ClassNode node = new ClassNode();
        node.name = name;
        MethodNode m = new MethodNode();
        m.name = "example";
        for (String fact : facts) {
            if (fact.startsWith("java/") || fact.startsWith("javax/")) {
                int i = fact.indexOf('.');
                m.instructions.add(new MethodInsnNode(182,fact.substring(0,i),fact.substring(i+1),"()V",false));
            } else m.instructions.add(new LdcInsnNode(fact));
        }
        node.methods.add(m);
        rule.checkClass(new ClassEntry("a.jar!/"+name+".class",node));
    }

    private void mod(String archive) {
        String json = "{\"entrypoints\":{\"main\":[\"original.Main\",{\"value\":\"extra.Addition\"}]}}";
        rule.checkResource(new ResourceEntry("a.jar!/fabric.mod.json","fabric.mod.json",json.getBytes(StandardCharsets.UTF_8)));
        rule.checkResource(new ResourceEntry(archive+"!/asset.tmp","asset.tmp",new byte[140000]));
        sample("extra/Addition","java/lang/ProcessBuilder.start","java/net/URL.openConnection","java/nio/file/Files.write");
    }
    @Test void isolatedMarkerIsNotFamilyEvidence() {
        sample("pkg/One","strigoi","config.txt","java/net/URL.openConnection");
        sample("other/Two","javax/crypto/Cipher.getInstance");
        assertTrue(rule.finish().isEmpty());
    }
    @Test void compoundProfilesAreTentative() {
        sample("a/One","strigoi","config.txt","javax/crypto/Cipher.getInstance","java/net/URL.openConnection");
        sample("b/Two","libwebgl64.jar","systemd/user","java/net/URL.openConnection","java/nio/file/Files.write");
        sample("c/Three","cmstp.exe","javaw.exe","stub.vbs","java/lang/ProcessBuilder.start","java/nio/file/Files.write");
        sample("d/Four","pastebin.com/raw/xCa3vSiP","Wireshark.exe","java/net/URL.openConnection","java/util/Base64$Decoder.decode");
        var findings = rule.finish();
        assertEquals(4,findings.size());
        for (var f:findings) {
            assertTrue(f.evidence().contains("confidence=heuristic"));
            assertTrue(f.evidence().contains("hypothesis=FAMILY_PROFILE"));
        }
    }

    @Test void silentNetProfileRequiresMultipleProcessClasses() {
        mod("a.jar");
        rule.checkResource(new ResourceEntry("a.jar!/assets/model.tmp","assets/model.tmp",new byte[140000]));
        sample("extra/Second","java/lang/ProcessBuilder.start","java/net/Socket.getInputStream",
                "java/net/Socket.getOutputStream","java/lang/reflect/Method.invoke");
        sample("extra/Third","java/lang/Runtime.exec");
        assertTrue(rule.finish().stream().anyMatch(f -> f.evidence().contains("family=SilentNet")
                && f.evidence().contains("confidence=heuristic")));
    }
    @Test void foreignEntry() {
        mod("a.jar");
        assertTrue(rule.finish().getFirst().evidence().contains("hypothesis=INFECTED_MOD"));
        assertTrue(rule.finish().isEmpty());
    }
    @Test void nestedDependencyDoesNotSupplyPayload() {
        mod("a.jar!/nested.jar");
        assertTrue(rule.finish().isEmpty());
    }
    @Test void differentPackagesDoNotCombine() {
        sample("accounts/Store","launcher_accounts.json","labymod_accounts.json","java/nio/file/Files.readString");
        sample("update/Version","javax/net/ssl/HttpsURLConnection.getOutputStream");
        assertTrue(rule.finish().isEmpty());
    }
    @Test void ordinaryLoginDoesNotImplyTheft() {
        sample("auth/Login","accessToken","refreshToken","java/net/http/HttpClient.send");
        assertTrue(rule.finish().isEmpty());
    }
    @Test void multiStoreAndTls() {
        sample("accounts/Store","launcher_accounts.json","labymod_accounts.json","java/nio/file/Files.readString");
        sample("accounts/Transport","javax/net/ssl/HttpsURLConnection.getOutputStream");
        assertTrue(rule.finish().getFirst().evidence().contains("hypothesis=STEALER"));
    }
}
