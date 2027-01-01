/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli;

import io.github.elarnn.jarprobe.cli.ScanReport.ServerActivity;
import io.github.elarnn.jarprobe.core.Finding;
import io.github.elarnn.jarprobe.core.RiskLevel;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;

/**
 * A real server starting up does a great deal by itself: the loader defines thousands of Minecraft classes and
 * writes the remapped ones to a file system of its own, the logger opens its files, netty opens its sockets. None of
 * it is the mod's doing, and 22 thousand lines of it hide the ten that are.
 *
 * The agent records the frames of the application code under every event. If none of them belongs to the scanned
 * jar, the mod's code was not on the stack: the event is the server's own. Whatever the mod does - even through the
 * loader's callbacks, a mixin or a thread it started - has a frame of its class on the stack, so it stays in the report.
 * The one exception is the loader reading an ordinary class when the mod first uses it, see {@link #ordinaryLoading}.
 * Critical findings, derived rules and the start of a process never go into the summary, except for the question the
 * console of the server asks about its terminal, see {@link #terminalQuestion}.
 */
final class ServerNoise {

    private static final int MAX_EXAMPLES = 4;
    private static final int NESTED_JAR_DEPTH = 2;

    /** Packages with the class loaders of Fabric, Forge and NeoForge. */
    private static final List<String> LOADERS = List.of("net.fabricmc.loader.impl.launch.knot.", "cpw.mods.",
            "net.neoforged.fml.classloading.");

    /** The event bus of Forge makes a class "__Owner_method_Event" for every event handler of a mod. */
    private static final String EVENT_BUS = "net.minecraftforge.eventbus.ModLauncherFactory.createWrapper";

    /** The console library of Forge and NeoForge, and what it starts to find out which terminal it has. */
    private static final String CONSOLE = "org.jline.utils.ExecHelper";
    private static final Set<String> TERMINAL_QUESTIONS = Set.of("command=[tty]", "command=[tty.exe]");

    private ServerNoise() {
    }

    /** What was left to the mod and what was the server's own business. */
    record Split(List<Finding> mine, List<Finding> server) {
    }

    /** Binary names of all classes in the jar and in the jars nested in it (jar-in-jar of Fabric and Forge). */
    static Set<String> classesOf(Path jar) throws IOException {
        Set<String> classes = new HashSet<>();
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            for (ZipEntry entry : zip.stream().toList()) {
                if (entry.isDirectory()) {
                    continue;
                }
                String name = entry.getName();
                if (name.endsWith(".class")) {
                    classes.add(binaryName(name));
                } else if (name.endsWith(".jar")) {
                    try (InputStream in = zip.getInputStream(entry)) {
                        nested(in, classes, NESTED_JAR_DEPTH - 1);
                    } catch (IOException e) {
                        // A broken nested archive: the static analysis reports it, here it only adds no names.
                    }
                }
            }
        }
        return classes;
    }

    private static void nested(InputStream in, Set<String> classes, int depth) throws IOException {
        ZipInputStream zip = new ZipInputStream(in);
        for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
            String name = entry.getName();
            if (entry.isDirectory()) {
                continue;
            }
            if (name.endsWith(".class")) {
                classes.add(binaryName(name));
            } else if (name.endsWith(".jar") && depth > 0) {
                nested(zip, classes, depth - 1);
            }
        }
    }

    static String binaryName(String entryName) {
        String name = entryName.startsWith("META-INF/versions/")
                ? entryName.substring(entryName.indexOf('/', "META-INF/versions/".length()) + 1) : entryName;
        return name.substring(0, name.length() - ".class".length()).replace('/', '.');
    }

    /**
     * Dynamic findings: those without a single frame of the jar's classes are the server's.
     *
     * @param gameClasses classes the server or the client came with, see {@link TemplateClasses}
     */
    static Split splitDynamic(List<Finding> findings, Set<String> modClasses, Set<String> gameClasses) {
        List<Finding> mine = new ArrayList<>();
        List<Finding> server = new ArrayList<>();
        for (Finding finding : findings) {
            (serverOwn(finding, modClasses, gameClasses) ? server : mine).add(finding);
        }
        return new Split(mine, server);
    }

    /**
     * Static findings of the classes the server defined (their dumps): the server's own code is not the mod's.
     * A class of the jar itself stays: the dump of it only repeats what the scan of the jar has already seen.
     */
    static Split splitStatic(List<Finding> findings, Set<String> serverClasses) {
        List<Finding> mine = new ArrayList<>();
        List<Finding> server = new ArrayList<>();
        for (Finding finding : findings) {
            boolean dumped = finding.className() != null
                    && ReportSections.evidence(finding, "location=") != null
                    && ReportSections.evidence(finding, "location=").startsWith("jarprobe-dumps/")
                    && serverClasses.contains(finding.className());
            (dumped && finding.risk() != RiskLevel.CRITICAL ? server : mine).add(finding);
        }
        return new Split(mine, server);
    }

    /**
     * Names of the classes the server defined by itself: from the events that were found to be its own. A name the mod
     * has defined as well is not the server's: the dump may be either of the two.
     */
    static Set<String> definedClasses(Split dynamic, Set<String> modClasses) {
        Set<String> names = defined(dynamic.server());
        names.removeAll(defined(dynamic.mine()));
        names.removeAll(modClasses);
        return names;
    }

    private static Set<String> defined(List<Finding> findings) {
        Set<String> names = new HashSet<>();
        for (Finding finding : findings) {
            if ("CLASS_DEFINE".equals(ReportSections.evidence(finding, "event="))) {
                String name = ReportSections.evidence(finding, "name=");
                if (name != null) {
                    names.add(name);
                }
            }
        }
        return names;
    }

    private static boolean serverOwn(Finding finding, Set<String> modClasses, Set<String> gameClasses) {
        if (finding.risk() == RiskLevel.CRITICAL || ReportSections.evidence(finding, "derived=") != null
                || "PROCESS_START".equals(ReportSections.evidence(finding, "event="))
                && !terminalQuestion(finding, modClasses, gameClasses)
                || "SELF_RELAUNCH".equals(ReportSections.evidence(finding, "event="))) {
            return false;
        }
        for (String evidence : finding.evidence()) {
            if (evidence.startsWith("at ") && modClasses.contains(frameClass(evidence))) {
                return ordinaryLoading(finding, modClasses, gameClasses);
            }
        }
        return true;
    }

    /** The server's own console library starting exactly "tty", with no arguments: any other process stays. */
    private static boolean terminalQuestion(Finding finding, Set<String> modClasses, Set<String> gameClasses) {
        String nearest = finding.evidence().stream().filter(line -> line.startsWith("at ")).findFirst().orElse(null);
        return nearest != null && CONSOLE.equals(frameClass(nearest))
                && gameClasses.contains(CONSOLE) && !modClasses.contains(CONSOLE)
                && finding.evidence().stream().anyMatch(TERMINAL_QUESTIONS::contains);
    }

    /**
     * A loader defines a class when something first uses it, so the code of the mod is on the stack of thousands of
     * definitions it knows nothing about. Such a definition is ordinary when the loader itself went for a class: its
     * loadClass is on the stack, and above it there is only code the game came with. What the loader defines must also
     * be a class it could find, of the mod or of the game; a definition without a loader is a helper that Mixin makes
     * for the class being loaded, and one more kind of helper is asked for by the event bus of Forge. A loader of the
     * mod's own, bytes handed to the real one directly and a class nobody has seen stay with the mod.
     */
    private static boolean ordinaryLoading(Finding finding, Set<String> modClasses, Set<String> gameClasses) {
        String name = ReportSections.evidence(finding, "name=");
        String loader = ReportSections.evidence(finding, "loader=");
        if (!"CLASS_DEFINE".equals(ReportSections.evidence(finding, "event=")) || name == null || loader == null
                || !("-".equals(loader) || ofLoader(loader))) {
            return false;
        }
        boolean known = "-".equals(loader) || modClasses.contains(name) || gameClasses.contains(name);
        boolean handler = name.startsWith("__", name.lastIndexOf('.') + 1);
        if (!known && !handler) {
            return false;
        }
        boolean loading = false;
        for (String evidence : finding.evidence()) {
            if (!evidence.startsWith("at ")) {
                continue;
            }
            String owner = frameClass(evidence);
            if (modClasses.contains(owner) || !gameClasses.contains(owner)) {
                return false;
            }
            if (loading && frameCall(evidence).equals(EVENT_BUS)) {
                return true;
            }
            if (ofLoader(owner) && frameCall(evidence).equals(owner + ".loadClass")) {
                if (known) {
                    return true;
                }
                loading = true;
            } else if (loading) {
                return false;
            }
        }
        return false;
    }

    private static boolean ofLoader(String className) {
        return LOADERS.stream().anyMatch(className::startsWith);
    }

    /** "at pkg.Class.method(File.java:12)" - the class name. */
    static String frameClass(String frame) {
        String call = frameCall(frame);
        int dot = call.lastIndexOf('.');
        return dot < 0 ? call : call.substring(0, dot);
    }

    private static String frameCall(String frame) {
        int paren = frame.indexOf('(');
        String call = frame.substring(3, paren < 0 ? frame.length() : paren);
        return call.substring(call.lastIndexOf('/') + 1);
    }

    /** One summary for everything taken out, or null if there was nothing. */
    static ServerActivity summarize(List<Finding> dynamic, List<Finding> statics) {
        if (dynamic.isEmpty() && statics.isEmpty()) {
            return null;
        }
        RiskLevel max = RiskLevel.INFO;
        Map<String, Finding> byKind = new LinkedHashMap<>();
        List<Finding> all = new ArrayList<>(dynamic);
        all.sort(Comparator.comparing(Finding::risk).reversed());
        for (Finding finding : all) {
            max = max.compareTo(finding.risk()) >= 0 ? max : finding.risk();
            byKind.putIfAbsent(finding.category() + "/" + ReportSections.evidence(finding, "event="), finding);
        }
        for (Finding finding : statics) {
            max = max.compareTo(finding.risk()) >= 0 ? max : finding.risk();
        }
        List<String> examples = byKind.values().stream().map(Finding::description).limit(MAX_EXAMPLES).toList();
        return new ServerActivity(dynamic.size(), statics.size(), max, examples);
    }
}
