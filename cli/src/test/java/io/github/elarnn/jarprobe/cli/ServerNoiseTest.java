/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli;

import io.github.elarnn.jarprobe.core.Category;
import io.github.elarnn.jarprobe.core.Finding;
import io.github.elarnn.jarprobe.core.Libraries;
import io.github.elarnn.jarprobe.core.RiskLevel;
import io.github.elarnn.jarprobe.core.Source;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A real server loading a mod produces thousands of events of its own. Only the ones with the mod's code on the
 * stack are the mod's behaviour; the rest become one summary and do not touch the verdict.
 */
class ServerNoiseTest {

    private static final ScanReport.Target TARGET = new ScanReport.Target("mod.jar", 1, "00");
    private static final ScanReport.Run RUN = new ScanReport.Run(true, null, 0, false, 10, "work");
    private static final Set<String> MOD = Set.of("org.example.Mod", "org.example.Mod$Task");

    @TempDir
    Path tempDir;

    @Test
    void theServersOwnClassLoadingDoesNotMakeTheModSuspicious() {
        List<Finding> dynamic = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            dynamic.add(define("net.minecraft.class_" + i, "net.fabricmc.loader.impl.launch.knot.KnotClassLoader",
                    "net.fabricmc.loader.impl.launch.knot.KnotClassLoader.defineClassFwd(KnotClassLoader.java:165)",
                    "org.apache.logging.log4j.core.Loader.load(Loader.java:1)"));
        }
        dynamic.add(file("/net/minecraft/class_1.class", "net.fabricmc.loader.impl.lib.tinyremapper.OutputConsumerPath"));

        ScanReport report = build(List.of(), dynamic);

        assertEquals(Verdict.CLEAN, report.verdict());
        assertTrue(report.dynamicOnly().isEmpty(), report.dynamicOnly().toString());
        assertNotNull(report.serverActivity());
        assertEquals(51, report.serverActivity().events());
        assertEquals(RiskLevel.HIGH, report.serverActivity().maxRisk());
        assertEquals(0L, report.totals().get(RiskLevel.HIGH));
    }

    @Test
    void anEventWithTheModOnTheStackStaysEvenWhenTheLoaderIsAtTheTop() {
        Finding fromMod = define("org.example.Payload", "net.fabricmc.loader.impl.launch.knot.KnotClassLoader",
                "net.fabricmc.loader.impl.launch.knot.KnotClassLoader.defineClassFwd(KnotClassLoader.java:165)",
                "org.example.Mod$Task.run(Mod.java:20)");
        Finding fromServer = define("net.minecraft.class_5", "net.fabricmc.loader.impl.launch.knot.KnotClassLoader",
                "net.fabricmc.loader.impl.launch.knot.KnotClassLoader.defineClassFwd(KnotClassLoader.java:165)");

        ScanReport report = build(List.of(), List.of(fromMod, fromServer));

        assertEquals(List.of(fromMod), report.dynamicOnly());
        assertEquals(Verdict.SUSPICIOUS, report.verdict());
        assertEquals(1, report.serverActivity().events());
    }

    @Test
    void aProcessStartIsNeverTakenOutEvenWithoutTheModOnTheStack() {
        Finding process = new Finding(Source.DYNAMIC, Category.PROCESS, RiskLevel.HIGH, "net.minecraft.class_9", "run",
                "Запуск процесса", List.of("event=PROCESS_START", "command=[cmd]", "at net.minecraft.class_9.run(A.java:1)"));

        ScanReport report = build(List.of(), List.of(process));

        assertEquals(List.of(process), report.dynamicOnly());
        assertNull(report.serverActivity());
    }

    @Test
    void staticFindingsInTheClassesTheServerDefinedGoWithThem() {
        Finding define = define("net.minecraft.class_7", "net.fabricmc.loader.impl.launch.knot.KnotClassLoader",
                "net.fabricmc.loader.impl.launch.knot.KnotClassLoader.defineClassFwd(KnotClassLoader.java:165)");
        Finding inDump = new Finding(Source.STATIC, Category.REFLECTION, RiskLevel.LOW, "net.minecraft.class_7", "m",
                "Вызов Method.invoke()", List.of("api=java.lang.reflect.Method.invoke",
                "location=jarprobe-dumps/net.minecraft.class_7-12.class"));
        Finding inJar = new Finding(Source.STATIC, Category.REFLECTION, RiskLevel.LOW, "org.example.Mod", "m",
                "Вызов Method.invoke()", List.of("api=java.lang.reflect.Method.invoke", "location=org/example/Mod.class"));

        ScanReport report = build(List.of(inDump, inJar), List.of(define));

        assertEquals(List.of(inJar), report.staticOnly());
        assertEquals(1, report.serverActivity().classes());
    }

    @Test
    void nothingIsTakenOutWhenTheRunWasNotOnAServer() {
        Finding define = define("net.minecraft.class_7", "net.fabricmc.loader.impl.launch.knot.KnotClassLoader",
                "net.fabricmc.loader.impl.launch.knot.KnotClassLoader.defineClassFwd(KnotClassLoader.java:165)");

        ScanReport report = ReportBuilder.build(TARGET, List.of(), RUN, List.of(define), null, Libraries.DEFAULT, null);

        assertEquals(List.of(define), report.dynamicOnly());
        assertNull(report.serverActivity());
    }

    @Test
    void classesOfTheJarIncludeTheNestedJars() throws IOException {
        byte[] nested = zip(new String[]{"org/lib/Helper.class", "META-INF/versions/17/org/lib/Fast.class"}, null);
        Path jar = tempDir.resolve("mod.jar");
        Files.write(jar, zip(new String[]{"org/example/Mod.class", "fabric.mod.json", "META-INF/jars/lib.jar"}, nested));

        assertEquals(Set.of("org.example.Mod", "org.lib.Helper", "org.lib.Fast"), ServerNoise.classesOf(jar));
    }

    @Test
    void theClassOfAFrameIsReadFromTheLine() {
        assertEquals("a.b.C$D", ServerNoise.frameClass("at a.b.C$D.run(C.java:7)"));
        assertEquals("a.b.C", ServerNoise.frameClass("at app//a.b.C.<init>(C.java:7)"));
    }

    private static ScanReport build(List<Finding> staticFindings, List<Finding> dynamic) {
        return ReportBuilder.build(TARGET, staticFindings, RUN, dynamic, null, Libraries.DEFAULT, MOD);
    }

    private static Finding define(String name, String className, String... frames) {
        List<String> evidence = new ArrayList<>(List.of("event=CLASS_DEFINE", "name=" + name,
                "via=java.lang.ClassLoader.defineClass"));
        for (String frame : frames) {
            evidence.add("at " + frame);
        }
        return new Finding(Source.DYNAMIC, Category.CLASS_LOADING, RiskLevel.HIGH, className, "defineClassFwd",
                "Определение класса " + name + " в рантайме через java.lang.ClassLoader.defineClass", evidence);
    }

    private static Finding file(String path, String className) {
        return new Finding(Source.DYNAMIC, Category.FILE, RiskLevel.LOW, className, "accept", "Запись в файл " + path,
                List.of("event=FILE_WRITE", "path=" + path, "at " + className + ".accept(OutputConsumerPath.java:197)"));
    }

    private static byte[] zip(String[] names, byte[] nestedJar) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream out = new ZipOutputStream(bytes)) {
            for (String name : names) {
                out.putNextEntry(new ZipEntry(name));
                if (name.endsWith(".jar") && nestedJar != null) {
                    out.write(nestedJar);
                } else {
                    out.write(1);
                }
                out.closeEntry();
            }
        }
        return bytes.toByteArray();
    }
}
