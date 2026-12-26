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
import io.github.elarnn.jarprobe.staticanalysis.rules.SensitivePathRule;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Distinguish literal paths from observed read attempts and tune capabilities by library and destination.
 * Keep the original risk and the reason for every adjustment in evidence.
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
            if (finding.category() == Category.FILE && finding.risk() == RiskLevel.HIGH
                    && ReportSections.evidence(finding, "string=") != null
                    && ReportSections.evidence(finding, "pattern=") != null) {
                return moved(finding, RiskLevel.MEDIUM, Lang.t("path literal only", "только строка с путём"));
            }
            return inLibrary(finding, libraries);
        }
        if (finding.category() == Category.FILE && finding.risk().compareTo(RiskLevel.HIGH) < 0) {
            String path = ReportSections.evidence(finding, "path=");
            String event = ReportSections.evidence(finding, "event=");
            if (path != null && ("FILE_WRITE".equals(event) || "FILE_READ_WRITE".equals(event))
                    && startupPath(path)) {
                return moved(finding, RiskLevel.HIGH, Lang.t("startup directory", "каталог автозагрузки"));
            }
            if (path != null && ("FILE_READ".equals(event) || "FILE_READ_WRITE".equals(event))) {
                for (var pattern : SensitivePathRule.DEFAULT_PATTERNS) {
                    if (pattern.pattern().matcher(path).find()) {
                        return moved(finding, RiskLevel.HIGH, Lang.t("attempt to read ", "попытка чтения — ")
                                + pattern.description());
                    }
                }
            }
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
        if ("-1".equals(ReportSections.evidence(finding, "port="))) {
            return finding.risk().compareTo(RiskLevel.LOW) <= 0 ? finding : moved(finding, RiskLevel.LOW,
                    Lang.t("non-IP socket", "сокет без IP-адреса"));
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

    static boolean startupPath(String path) {
        String normalized = path.replace('\\', '/').toLowerCase(Locale.ROOT);
        return normalized.contains("/start menu/programs/startup/") || normalized.contains("/.config/autostart/")
                || normalized.contains("/library/launchagents/");
    }

    static boolean local(String host) {
        String value = host.toLowerCase(Locale.ROOT);
        if (value.equals("localhost") || value.equals("localhost.") || value.endsWith(".localhost")
                || value.equals("::1") || value.equals("0:0:0:0:0:0:0:1") || value.equals("[::1]")) {
            return true;
        }
        if (!ipv4(value)) {
            return false;
        }
        String[] parts = value.split("\\.");
        int a = Integer.parseInt(parts[0]);
        int b = Integer.parseInt(parts[1]);
        return a == 127 || a == 10 || (a == 192 && b == 168) || (a == 169 && b == 254)
                || (a == 172 && b >= 16 && b <= 31) || value.equals("0.0.0.0");
    }

    private static boolean ipv4(String host) {
        if (!IPV4.matcher(host).matches()) {
            return false;
        }
        for (String part : host.split("\\.")) {
            if (Integer.parseInt(part) > 255) {
                return false;
            }
        }
        return true;
    }

    private static boolean publicIp(String host) {
        return ipv4(host) && !local(host);
    }

    private static RiskLevel lower(RiskLevel risk) {
        return RiskLevel.values()[risk.ordinal() - 1];
    }

    private static RiskLevel raise(RiskLevel risk) {
        return risk == RiskLevel.CRITICAL ? risk : RiskLevel.values()[risk.ordinal() + 1];
    }
}
