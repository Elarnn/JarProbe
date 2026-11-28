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
 * Critical findings, derived rules and the start of a process never go into the summary.
 */
final class ServerNoise {

    private static final int MAX_EXAMPLES = 4;
    private static final int NESTED_JAR_DEPTH = 2;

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

    private static String binaryName(String entryName) {
        String name = entryName.startsWith("META-INF/versions/")
                ? entryName.substring(entryName.indexOf('/', "META-INF/versions/".length()) + 1) : entryName;
        return name.substring(0, name.length() - ".class".length()).replace('/', '.');
    }

    /** Dynamic findings: those without a single frame of the jar's classes are the server's. */
    static Split splitDynamic(List<Finding> findings, Set<String> modClasses) {
        List<Finding> mine = new ArrayList<>();
        List<Finding> server = new ArrayList<>();
        for (Finding finding : findings) {
            (serverOwn(finding, modClasses) ? server : mine).add(finding);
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

    /** Names of the classes the server defined by itself: from the events that were found to be its own. */
    static Set<String> definedClasses(List<Finding> serverFindings, Set<String> modClasses) {
        Set<String> names = new HashSet<>();
        for (Finding finding : serverFindings) {
            if ("CLASS_DEFINE".equals(ReportSections.evidence(finding, "event="))) {
                String name = ReportSections.evidence(finding, "name=");
                if (name != null && !modClasses.contains(name)) {
                    names.add(name);
                }
            }
        }
        return names;
    }

    private static boolean serverOwn(Finding finding, Set<String> modClasses) {
        if (finding.risk() == RiskLevel.CRITICAL || ReportSections.evidence(finding, "derived=") != null
                || "PROCESS_START".equals(ReportSections.evidence(finding, "event="))
                || "SELF_RELAUNCH".equals(ReportSections.evidence(finding, "event="))) {
            return false;
        }
        for (String evidence : finding.evidence()) {
            if (evidence.startsWith("at ") && modClasses.contains(frameClass(evidence))) {
                return false;
            }
        }
        // The loader defines the classes of the mod itself the same way: that is loading, not a class made at runtime.
        return true;
    }

    /** "at pkg.Class.method(File.java:12)" - the class name. */
    static String frameClass(String frame) {
        int paren = frame.indexOf('(');
        String call = frame.substring(3, paren < 0 ? frame.length() : paren);
        int slash = call.lastIndexOf('/');
        if (slash >= 0) {
            call = call.substring(slash + 1);
        }
        int dot = call.lastIndexOf('.');
        return dot < 0 ? call : call.substring(0, dot);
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
