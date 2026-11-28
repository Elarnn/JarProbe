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
import io.github.elarnn.jarprobe.core.Lang;
import io.github.elarnn.jarprobe.core.Libraries;
import io.github.elarnn.jarprobe.core.Libraries.Library;
import io.github.elarnn.jarprobe.core.RiskLevel;
import io.github.elarnn.jarprobe.core.Source;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The same capability is not equally dangerous everywhere. Runtime.exec in the updater of a well-known
 * library is not the same as Runtime.exec in unknown code, and a connection to localhost is not the same
 * as a connection to a bare IP address on the internet. This step moves the risk of such findings by one
 * step and writes down why in the evidence, so the change is always visible in the report.
 *
 * Only capabilities are moved - a call of a dangerous API (evidence api=) and a recorded connection.
 * Findings that are evidence by themselves (a sensitive path, a dead drop, corrupted bytecode) are left alone.
 */
final class RiskTuning {

    /** Addresses from which mods and loaders legitimately download: an update is not an exfiltration. */
    private static final Set<String> KNOWN_HOSTS = Set.of(
            "maven.fabricmc.net", "meta.fabricmc.net", "maven.neoforged.net", "maven.minecraftforge.net",
            "files.minecraftforge.net", "repo1.maven.org", "repo.maven.apache.org", "jitpack.io",
            "api.modrinth.com", "cdn.modrinth.com", "api.curseforge.com", "mediafilez.forgecdn.net",
            "libraries.minecraft.net", "launchermeta.mojang.com", "piston-meta.mojang.com",
            "sessionserver.mojang.com", "api.mojang.com", "api.minecraftservices.com");

    private static final Pattern IPV4 = Pattern.compile("^\\d{1,3}(\\.\\d{1,3}){3}$");

    private RiskTuning() {
    }

    static List<Finding> tune(List<Finding> findings) {
        return tune(findings, Libraries.DEFAULT);
    }

    /** @param libraries packages whose code is not the jar's own; the tests pass their own list */
    static List<Finding> tune(List<Finding> findings, List<Library> libraries) {
        List<Finding> tuned = new ArrayList<>(findings.size());
        for (Finding finding : findings) {
            tuned.add(tune(finding, libraries));
        }
        return tuned;
    }

    private static Finding tune(Finding finding, List<Library> libraries) {
        // A derived rule has already weighed the whole picture; moving its risk would undo that work.
        if (ReportSections.evidence(finding, "derived=") != null) {
            return finding;
        }
        if (finding.source() == Source.STATIC) {
            return inLibrary(finding, libraries);
        }
        return byDestination(finding);
    }

    /** A dangerous call inside a known library is one step quieter: that is its own code, not the author's. */
    private static Finding inLibrary(Finding finding, List<Library> libraries) {
        if (ReportSections.evidence(finding, "api=") == null) {
            return finding;
        }
        Library library = Libraries.of(finding.className(), libraries);
        if (library == null || finding.risk() == RiskLevel.CRITICAL || finding.risk().compareTo(RiskLevel.LOW) <= 0) {
            return finding;
        }
        return moved(finding, lower(finding.risk()), Lang.t("library code ", "код библиотеки ") + library.name());
    }

    /** Where the run actually connected: a loopback or a known mod repository is not an exfiltration channel. */
    private static Finding byDestination(Finding finding) {
        String host = ReportSections.evidence(finding, "host=");
        if (host == null || finding.category() != Category.NETWORK) {
            return finding;
        }
        if (local(host)) {
            return finding.risk().compareTo(RiskLevel.LOW) <= 0
                    ? finding : moved(finding, RiskLevel.LOW, Lang.t("a local address: ", "адрес локальный: ") + host);
        }
        if (KNOWN_HOSTS.contains(host.toLowerCase(Locale.ROOT))) {
            return finding.risk().compareTo(RiskLevel.LOW) <= 0
                    ? finding : moved(finding, lower(finding.risk()), Lang.t("a known host: ", "известный хост: ") + host);
        }
        // An address written as digits has no owner behind it: nobody buys a certificate for it by accident.
        if (publicIp(host) && finding.risk() != RiskLevel.CRITICAL) {
            return moved(finding, raise(finding.risk()), Lang.t("the address is a numeric IP: ", "адрес задан числовым IP: ") + host);
        }
        return finding;
    }

    private static Finding moved(Finding finding, RiskLevel risk, String reason) {
        List<String> evidence = new ArrayList<>(finding.evidence());
        evidence.add("risk=" + finding.risk() + " → " + risk + " (" + reason + ")");
        return new Finding(finding.source(), finding.category(), risk, finding.className(), finding.methodName(),
                finding.description(), evidence);
    }

    static boolean local(String host) {
        String value = host.toLowerCase(Locale.ROOT);
        return value.equals("localhost") || value.startsWith("localhost.") || value.startsWith("127.")
                || value.equals("::1") || value.equals("0:0:0:0:0:0:0:1") || value.equals("0.0.0.0")
                || value.startsWith("10.") || value.startsWith("192.168.") || value.startsWith("169.254.")
                || value.startsWith("[::1]") || privateClassB(value);
    }

    /** 172.16.0.0/12 - private addresses only from 172.16 to 172.31. */
    private static boolean privateClassB(String host) {
        if (!host.startsWith("172.")) {
            return false;
        }
        int dot = host.indexOf('.', 4);
        try {
            int second = Integer.parseInt(host.substring(4, dot < 0 ? host.length() : dot));
            return second >= 16 && second <= 31;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static boolean publicIp(String host) {
        return IPV4.matcher(host).matches() && !local(host);
    }

    private static RiskLevel lower(RiskLevel risk) {
        return RiskLevel.values()[risk.ordinal() - 1];
    }

    private static RiskLevel raise(RiskLevel risk) {
        return risk == RiskLevel.CRITICAL ? risk : RiskLevel.values()[risk.ordinal() + 1];
    }
}
