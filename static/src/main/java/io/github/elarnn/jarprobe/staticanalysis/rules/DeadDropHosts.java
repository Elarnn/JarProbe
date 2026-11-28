/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.staticanalysis.rules;

import io.github.elarnn.jarprobe.core.Lang;
import io.github.elarnn.jarprobe.core.RiskLevel;

import java.util.List;
import java.util.regex.Pattern;

/**
 * Hosts from which the next stage is usually taken: paste services, raw file hosting, temporary tunnels.
 * One list for the bytecode (a string in a class) and for the run (the host of a connection), so that
 * the same address is called the same thing in both halves of the report. The patterns are applied to
 * the host name; JarProbe never opens these addresses.
 */
public final class DeadDropHosts {

    /**
     * A pattern searched anywhere in the host name, the risk of such an address and what it is.
     * {@code executableRisk} is the risk when the path of a URL points at something executable;
     * it is null for hosts where the path changes nothing.
     */
    public record HostPattern(Pattern pattern, RiskLevel risk, RiskLevel executableRisk, String english,
                              String russian) {

        /** A pattern with one description for both languages (the tests and a configured list). */
        public static HostPattern of(String regex, RiskLevel risk, String description) {
            return of(regex, risk, description, description);
        }

        public static HostPattern of(String regex, RiskLevel risk, String english, String russian) {
            return new HostPattern(Pattern.compile(regex, Pattern.CASE_INSENSITIVE), risk, null, english, russian);
        }

        /** A host that serves any file: a data file is a note, an executable one is the next stage. */
        public static HostPattern ofFiles(String regex, RiskLevel risk, RiskLevel executableRisk, String english,
                                          String russian) {
            return new HostPattern(Pattern.compile(regex, Pattern.CASE_INSENSITIVE), risk, executableRisk, english,
                    russian);
        }

        /** What lies at such a host, in the current language. */
        public String description() {
            return Lang.t(english, russian);
        }

        /** The risk of this address: for a host that serves files the extension of the path decides. */
        public RiskLevel riskOf(String url) {
            return executableRisk != null && EXECUTABLE_PATH.matcher(url == null ? "" : url).find()
                    ? executableRisk : risk;
        }
    }

    // A json, a png or a text file from raw.githubusercontent.com is data; these are code or a payload.
    private static final Pattern EXECUTABLE_PATH = Pattern.compile(
            "(?i)\\.(jar|class|dll|exe|bin|so|dylib|msi|bat|cmd|ps1|vbs|sh|py|js|lua|dat|tmp|zip)(?:[?#]|$)");

    public static final List<HostPattern> DEFAULT = List.of(
            // Not a list of names: dpaste, pastebin, paste.ee and pastes.io are all the same thing.
            HostPattern.of("(^|\\.)d?paste", RiskLevel.HIGH, "a paste service", "паста-сервис"),
            HostPattern.of("(^|\\.)(hastebin|ghostbin|privatebin|rentry|justpaste)", RiskLevel.HIGH, "a paste service",
                    "паста-сервис"),
            HostPattern.ofFiles("^(raw|gist)\\.githubusercontent\\.com$", RiskLevel.MEDIUM, RiskLevel.HIGH,
                    "files served from GitHub past the repository page",
                    "раздача файлов с GitHub в обход страницы репозитория"),
            HostPattern.of("(^|\\.)(transfer\\.sh|anonfiles\\.com|file\\.io|tmpfiles\\.org|bashupload\\.com)$",
                    RiskLevel.HIGH, "an anonymous file dump", "анонимная файлопомойка"),
            HostPattern.of("(^|\\.)(ngrok\\.(io|app|dev)|trycloudflare\\.com|loca\\.lt|serveo\\.net)$", RiskLevel.HIGH,
                    "a temporary tunnel to someone else's machine", "временный туннель к чужой машине"),
            HostPattern.of("(^|\\.)(onrender\\.com|glitch\\.me|repl\\.co|replit\\.dev)$", RiskLevel.MEDIUM,
                    "free hosting - a common source of the next stage",
                    "бесплатный хостинг — частый источник следующей стадии"),
            HostPattern.of("^cdn\\.discordapp\\.com$", RiskLevel.MEDIUM,
                    "a Discord attachment - a common way to hand out a file",
                    "вложение Discord — частый способ раздать файл")
    );

    private static final Pattern URL_HOST = Pattern.compile("(?i)^[a-z][a-z0-9+.-]*://(?:[^/@\s]*@)?([^/:?#\s]+)");

    private DeadDropHosts() {
    }

    /**
     * The address inside a URL. A bare name is not accepted on purpose: in the bytecode a package name
     * looks exactly like a host, and io.github.elarnn.samples.paste is not a paste service.
     */
    public static HostPattern inUrl(String url, List<HostPattern> patterns) {
        String host = host(url);
        return host == null ? null : inHost(host, patterns);
    }

    public static HostPattern inUrl(String url) {
        return inUrl(url, DEFAULT);
    }

    /** The host as it is known to be a host: the address of a connection the agent recorded. */
    public static HostPattern inHost(String host, List<HostPattern> patterns) {
        if (host == null || host.isBlank()) {
            return null;
        }
        for (HostPattern pattern : patterns) {
            if (pattern.pattern().matcher(host.trim()).find()) {
                return pattern;
            }
        }
        return null;
    }

    public static HostPattern inHost(String host) {
        return inHost(host, DEFAULT);
    }

    private static String host(String value) {
        if (value == null) {
            return null;
        }
        var matcher = URL_HOST.matcher(value.trim());
        return matcher.find() ? matcher.group(1) : null;
    }
}
