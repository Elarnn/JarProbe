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
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The scanner with default rules on the built samples from test-samples. */
class StaticSamplesTest {

    private static final Path SAMPLES_DIR = Path.of(System.getProperty("jarprobe.samplesDir"));
    private static final String SAMPLES = "io.github.elarnn.jarprobe.samples.";

    private final JarScanner scanner = JarScanner.withDefaultRules();

    @Test
    void netSampleSocket() throws IOException {
        List<Finding> network = ofCategory(scan("net-sample"), Category.NETWORK);

        assertEquals(1, network.size(), network.toString());
        Finding socket = network.get(0);
        assertEquals(Source.STATIC, socket.source());
        assertEquals(RiskLevel.MEDIUM, socket.risk());
        assertOrigin(socket, "net.NetSample", "main");
        assertTrue(socket.evidence().contains("api=java.net.Socket.<init>"), socket.evidence().toString());
    }

    @Test
    void fileSampleEveryFileApi() throws IOException {
        List<Finding> files = ofCategory(scan("file-sample"), Category.FILE);

        assertEquals(Set.of(
                "java.nio.file.Files.writeString",
                "java.io.FileInputStream.<init>",
                "java.io.RandomAccessFile.<init>",
                "java.io.FileOutputStream.<init>",
                "java.nio.file.Files.readAllBytes"), values(files, "api="));
        files.forEach(f -> assertOrigin(f, "file.FileSample", "main"));
    }

    @Test
    void execSampleBothProcessApis() throws IOException {
        List<Finding> processes = ofCategory(scan("exec-sample"), Category.PROCESS);

        assertEquals(Set.of("java.lang.ProcessBuilder.start", "java.lang.Runtime.exec"), values(processes, "api="));
        processes.forEach(f -> {
            assertEquals(RiskLevel.HIGH, f.risk());
            assertOrigin(f, "exec.ExecSample", "main");
        });
    }

    @Test
    void loaderSampleDynamicLoadingReflectionAndObfuscation() throws IOException {
        List<Finding> findings = scan("loader-sample");

        Finding defineClass = single(findings, f -> f.evidence().contains("api=java.lang.ClassLoader.defineClass"));
        assertOrigin(defineClass, "loader.LoaderSample$BytesClassLoader", "define");
        assertEquals(Set.of(
                "java.lang.ClassLoader.defineClass",
                "java.lang.invoke.MethodHandles$Lookup.defineClass",
                "java.net.URLClassLoader.<init>"), values(ofCategory(findings, Category.CLASS_LOADING), "api="));

        assertOrigin(single(findings, f -> f.evidence().contains("api=java.lang.reflect.Method.invoke")),
                "loader.LoaderSample", "runPayload");

        Finding payload = single(findings, f -> f.evidence().contains("content=класс Java"));
        assertEquals(RiskLevel.HIGH, payload.risk());
        assertOrigin(payload, "loader.LoaderSample", "main");

        // Class.forName gets its name from String.join, while getMethod("run") gets a constant: only the first is flagged.
        Finding runtimeName = single(findings, f -> f.evidence().stream().anyMatch(e -> e.startsWith("nameSource=")));
        assertOrigin(runtimeName, "loader.LoaderSample", "main");
        assertTrue(runtimeName.evidence().contains("nameSource=результат String.join()"), runtimeName.evidence().toString());
    }

    @Test
    void modSampleMetadataMixinsAndNestedJar() throws IOException {
        List<Finding> findings = scan("mod-sample");

        Finding fabric = single(findings, f -> f.evidence().contains("loader=fabric"));
        assertEquals(RiskLevel.INFO, fabric.risk());
        assertTrue(fabric.evidence().containsAll(List.of(
                "id=jarprobe-sample",
                "entrypoint.main=" + SAMPLES + "mod.ExampleMod",
                "mixinConfig=jarprobe-sample.mixins.json",
                "nestedJar=META-INF/jars/mod-lib.jar")), fabric.evidence().toString());

        // The multi-line description contains the line modId = "not-a-real-key" - the parser skips it.
        Finding forge = single(findings, f -> f.evidence().contains("loader=forge"));
        assertTrue(forge.evidence().containsAll(List.of("id=jarprobesample", "mixinConfig=jarprobe-sample.mixins.json")),
                forge.evidence().toString());

        Finding mixins = only(ofCategory(findings, Category.CLASS_LOADING));
        assertTrue(mixins.evidence().containsAll(List.of(
                "mixin.mixins=" + SAMPLES + "mod.mixin.ExampleMixin",
                "mixin.client=" + SAMPLES + "mod.mixin.ClientMixin")), mixins.evidence().toString());

        Finding webhook = only(ofCategory(findings, Category.NETWORK));
        assertEquals(RiskLevel.HIGH, webhook.risk());
        assertOrigin(webhook, "modlib.a", "d");
        assertTrue(location(webhook).startsWith("mod-sample.jar!/META-INF/jars/mod-lib.jar!/"), location(webhook));

        Finding names = only(ofCategory(findings, Category.OBFUSCATION));
        assertEquals(SAMPLES + "modlib.a", names.className());
    }

    @Test
    void forgeModSampleEntryPointAndNetworkCall() throws IOException {
        List<Finding> findings = scan("forge-mod-sample");

        Finding forge = only(ofCategory(findings, Category.METADATA).stream()
                .filter(f -> f.evidence().contains("loader=forge")).toList());
        assertTrue(forge.evidence().containsAll(List.of("id=forgemodsample", "version=1.0.0")), forge.evidence().toString());

        Finding modClass = single(findings, f -> f.evidence().contains("annotation=Lnet/minecraftforge/fml/common/Mod;"));
        assertEquals(SAMPLES + "forgemod.ForgeModInit", modClass.className());
        assertEquals(RiskLevel.INFO, modClass.risk());

        Finding socket = only(ofCategory(findings, Category.NETWORK));
        assertEquals("java.net.Socket.<init>", evidence(socket, "api="));
        assertOrigin(socket, "forgemod.ForgeModInit", "onInitialize");
    }

    private List<Finding> scan(String sample) throws IOException {
        return scanner.scan(SAMPLES_DIR.resolve(sample + ".jar"));
    }

    private static void assertOrigin(Finding finding, String sampleClass, String method) {
        assertEquals(SAMPLES + sampleClass, finding.className(), finding.toString());
        assertEquals(method, finding.methodName(), finding.toString());
    }

    private static Finding single(List<Finding> findings, Predicate<Finding> filter) {
        return only(findings.stream().filter(filter).toList());
    }

    private static Finding only(List<Finding> findings) {
        assertEquals(1, findings.size(), findings.toString());
        return findings.get(0);
    }

    private static List<Finding> ofCategory(List<Finding> findings, Category category) {
        return findings.stream().filter(f -> f.category() == category).toList();
    }

    private static Set<String> values(List<Finding> findings, String prefix) {
        return findings.stream()
                .flatMap(f -> f.evidence().stream())
                .filter(e -> e.startsWith(prefix))
                .map(e -> e.substring(prefix.length()))
                .collect(Collectors.toSet());
    }

    private static String location(Finding finding) {
        return values(List.of(finding), "location=").iterator().next();
    }

    private static String evidence(Finding finding, String prefix) {
        return finding.evidence().stream()
                .filter(e -> e.startsWith(prefix))
                .map(e -> e.substring(prefix.length()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("нет " + prefix + " в " + finding));
    }
}
