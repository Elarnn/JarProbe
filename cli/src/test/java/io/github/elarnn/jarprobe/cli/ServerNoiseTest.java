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
    private static final String KNOT = "net.fabricmc.loader.impl.launch.knot.KnotClassLoader";
    private static final String MIXIN = "org.spongepowered.asm.mixin.transformer.MixinTransformer";
    private static final Set<String> GAME = Set.of("net.minecraft.class_310", "com.google.gson.Gson", MIXIN, KNOT,
            "net.fabricmc.loader.impl.launch.knot.KnotClassDelegate");
    /** What the loader does when a class is first used, the nearest frame first. */
    private static final List<String> KNOT_LOADING = List.of(
            KNOT + ".defineClassFwd(KnotClassLoader.java:160)",
            "net.fabricmc.loader.impl.launch.knot.KnotClassDelegate.tryLoadClass(KnotClassDelegate.java:355)",
            "net.fabricmc.loader.impl.launch.knot.KnotClassDelegate.loadClass(KnotClassDelegate.java:218)",
            KNOT + ".loadClass(KnotClassLoader.java:119)");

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
    void anOrdinaryClassTheLoaderReadForTheModIsNotTheModsDoing() {
        List<Finding> dynamic = List.of(
                loaded("org.example.Mod$Task", KNOT, KNOT_LOADING, "org.example.Mod.onInitialize(Mod.java:9)"),
                loaded("net.minecraft.class_310", KNOT, KNOT_LOADING, "org.example.Mod.onInitialize(Mod.java:10)"),
                // The mod called a library, and the library needed one more class of its own.
                loaded("com.google.gson.Gson", KNOT, KNOT_LOADING, "com.google.gson.Helper.create(Helper.java:1)",
                        "org.example.Mod.onInitialize(Mod.java:11)"));

        ScanReport report = build(List.of(), dynamic);

        assertEquals(Verdict.CLEAN, report.verdict());
        assertTrue(report.dynamicOnly().isEmpty(), report.dynamicOnly().toString());
        assertEquals(3, report.serverActivity().events());
    }

    @Test
    void aHelperMixinMakesWhileTheLoaderLoadsAClassIsNotTheModsDoing() {
        List<String> transforming = new ArrayList<>(List.of(MIXIN + ".transformClass(MixinTransformer.java:234)"));
        transforming.addAll(KNOT_LOADING.subList(1, 4));
        Finding helper = loaded("?", "-", transforming, "org.example.Mod.onInitialize(Mod.java:9)");
        // The same, but the code of the mod was called in the middle of it: a plugin of its Mixin config.
        Finding plugin = loaded("?", "-", List.of(), "org.example.Mod.preApply(Mod.java:5)", transforming.get(0),
                transforming.get(1), transforming.get(2), transforming.get(3));
        Finding unknown = loaded("?", "-", List.of(), "org.example.Downloaded.make(Downloaded.java:5)", transforming.get(0),
                transforming.get(1), transforming.get(2), transforming.get(3), "org.example.Mod.onInitialize(Mod.java:9)");

        ScanReport report = build(List.of(), List.of(helper, plugin, unknown));

        assertEquals(List.of(plugin, unknown), report.dynamicOnly());
        assertEquals(1, report.serverActivity().events());
    }

    @Test
    void aClassTheLoaderCouldNotHaveReadByItselfStaysWithTheMod() {
        String mod = "org.example.Mod.onInitialize(Mod.java:9)";
        // A downloaded jar was added to the loader: nobody has seen such a class.
        Finding unknown = loaded("org.example.Downloaded", KNOT, KNOT_LOADING, mod);
        // The mod gave its own bytes to the loader under a familiar name, directly and through reflection.
        Finding direct = loaded("org.example.Mod$Task", KNOT, KNOT_LOADING.subList(0, 1), mod);
        Finding fromAbove = loaded("org.example.Mod$Task", KNOT, KNOT_LOADING.subList(0, 1), mod,
                KNOT + ".loadClass(KnotClassLoader.java:119)");
        // Another loader, and no loader at all (Lookup.defineClass).
        Finding url = loaded("org.example.Mod$Task", "java.net.URLClassLoader", List.of(), mod);
        Finding lookup = loaded("org.example.Mod$Task", "-", List.of(), mod);

        for (Finding finding : List.of(unknown, direct, fromAbove, url, lookup)) {
            ScanReport report = build(List.of(), List.of(finding));

            assertEquals(List.of(finding), report.dynamicOnly());
            assertEquals(Verdict.SUSPICIOUS, report.verdict(), finding.toString());
            assertNull(report.serverActivity());
        }
    }

    @Test
    void aLoaderTheJarBroughtUnderTheNameOfTheRealOneIsNotTrusted() {
        String fake = "net.fabricmc.loader.impl.launch.knot.Fake";
        Finding finding = loaded("net.minecraft.class_310", fake,
                List.of(fake + ".findClass(Fake.java:5)", fake + ".loadClass(Fake.java:3)"));

        ScanReport report = ReportBuilder.build(TARGET, List.of(), RUN, List.of(finding), null, Libraries.DEFAULT,
                Set.of(fake), GAME);

        assertEquals(List.of(finding), report.dynamicOnly());
        assertEquals(Verdict.SUSPICIOUS, report.verdict());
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
    void theHandlerClassesOfTheForgeEventBusAreNotTheModsDoing() {
        String loader = "cpw.mods.cl.ModuleClassLoader";
        String bus = "net.minecraftforge.eventbus.ModLauncherFactory";
        List<String> loading = List.of(loader + ".readerToClass(ModuleClassLoader.java:119)",
                loader + ".loadClass(ModuleClassLoader.java:135)");
        String wrapper = bus + ".createWrapper(ModLauncherFactory.java:24)";
        String init = "org.example.Mod.<init>(Mod.java:9)";
        String name = "org.example.__Mod_onTick_TickEvent";
        Set<String> game = Set.of(loader, bus);

        List<Finding> handler = List.of(loaded(name, loader, loading, wrapper, init));
        assertEquals(handler, ServerNoise.splitDynamic(handler, MOD, game).server());

        List<Finding> others = List.of(
                loaded("org.example.Payload", loader, loading, wrapper, init),
                loaded(name, loader, loading, init),
                loaded(name, loader, loading, init, wrapper),
                loaded(name, loader, loading.subList(0, 1), wrapper, init),
                loaded(name, "org.example.Loader", loading, wrapper, init));
        assertEquals(others, ServerNoise.splitDynamic(others, MOD, game).mine());
        // The jar brought an event bus of its own.
        assertEquals(handler, ServerNoise.splitDynamic(handler, Set.of("org.example.Mod", bus), game).mine());
    }

    @Test
    void onlyTheTerminalQuestionOfTheServersConsoleIsItsOwn() {
        String console = "org.jline.utils.ExecHelper";
        String jline = console + ".exec(ExecHelper.java:35)";
        String server = "net.minecrell.terminalconsole.TerminalConsoleAppender.initializeTerminal(A.java:234)";
        Set<String> game = Set.of(console);

        for (String command : List.of("tty", "tty.exe")) {
            assertEquals(1, ServerNoise.splitDynamic(List.of(process(command, jline, server)), MOD, game).server().size());
        }
        List<Finding> others = List.of(
                process("cmd, /c, tty", jline, server),
                process("tty.exe, x", jline, server),
                process("tty", jline, "org.example.Mod.onInitialize(Mod.java:9)"),
                process("tty", server, jline));
        assertEquals(others, ServerNoise.splitDynamic(others, MOD, game).mine());
        // The library is not the server's, or the jar brought one under the same name.
        List<Finding> question = List.of(process("tty", jline, server));
        assertEquals(question, ServerNoise.splitDynamic(question, MOD, Set.of()).mine());
        assertEquals(question, ServerNoise.splitDynamic(question, Set.of(console), game).mine());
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
    void theDumpOfAClassTheModHasDefinedTooStaysWithTheMod() {
        Finding ordinary = loaded("com.google.gson.Gson", KNOT, KNOT_LOADING, "org.example.Mod.onInitialize(Mod.java:9)");
        Finding own = loaded("com.google.gson.Gson", "java.net.URLClassLoader", List.of(),
                "org.example.Mod.onInitialize(Mod.java:10)");
        Finding inDump = new Finding(Source.STATIC, Category.REFLECTION, RiskLevel.LOW, "com.google.gson.Gson", "m",
                "Вызов Method.invoke()", List.of("api=java.lang.reflect.Method.invoke",
                "location=jarprobe-dumps/com.google.gson.Gson-12.class"));

        ScanReport ordinaryOnly = build(List.of(inDump), List.of(ordinary));
        ScanReport both = build(List.of(inDump), List.of(ordinary, own));

        assertEquals(1, ordinaryOnly.serverActivity().classes());
        assertEquals(0, both.serverActivity().classes());
        assertEquals(List.of(own), both.dynamicOnly());
    }

    @Test
    void nothingIsTakenOutWhenTheRunWasNotOnAServer() {
        Finding define = define("net.minecraft.class_7", "net.fabricmc.loader.impl.launch.knot.KnotClassLoader",
                "net.fabricmc.loader.impl.launch.knot.KnotClassLoader.defineClassFwd(KnotClassLoader.java:165)");

        ScanReport report = ReportBuilder.build(TARGET, List.of(), RUN, List.of(define), null, Libraries.DEFAULT, null, null);

        assertEquals(List.of(define), report.dynamicOnly());
        assertNull(report.serverActivity());
    }

    @Test
    void theLoaderOfTheNewestNeoForgeIsOrdinaryToo() {
        Finding define = loaded("org.example.Mod", "net.neoforged.fml.classloading.transformation.TransformingClassLoader",
                List.of("net.neoforged.fml.classloading.ModuleClassLoader.readerToClass(ModuleClassLoader.java:1)",
                        "net.neoforged.fml.classloading.ModuleClassLoader.loadClass(ModuleClassLoader.java:2)"));

        assertEquals(List.of(), build(List.of(), List.of(define)).dynamicOnly());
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
        return ReportBuilder.build(TARGET, staticFindings, RUN, dynamic, null, Libraries.DEFAULT, MOD, GAME);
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

    /** A class defined by the given loader: the frames of the loading, then those that made it happen. */
    private static Finding loaded(String name, String loader, List<String> loading, String... above) {
        List<String> evidence = new ArrayList<>(List.of("event=CLASS_DEFINE", "name=" + name, "loader=" + loader,
                "via=java.lang.ClassLoader.defineClass"));
        List<String> frames = new ArrayList<>(loading);
        frames.addAll(List.of(above));
        frames.forEach(frame -> evidence.add("at " + frame));
        return new Finding(Source.DYNAMIC, Category.CLASS_LOADING, RiskLevel.HIGH, ServerNoise.frameClass("at " + frames.get(0)),
                "defineClassFwd", "Определение класса " + name + " в рантайме через java.lang.ClassLoader.defineClass", evidence);
    }

    private static Finding process(String command, String... frames) {
        List<String> evidence = new ArrayList<>(List.of("event=PROCESS_START", "command=[" + command + "]",
                "via=java.lang.ProcessBuilder.start"));
        for (String frame : frames) {
            evidence.add("at " + frame);
        }
        return new Finding(Source.DYNAMIC, Category.PROCESS, RiskLevel.HIGH, ServerNoise.frameClass("at " + frames[0]),
                "exec", "Запуск процесса: " + command, evidence);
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
