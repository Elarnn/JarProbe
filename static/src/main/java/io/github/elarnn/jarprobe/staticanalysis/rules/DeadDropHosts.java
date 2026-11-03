package io.github.elarnn.jarprobe.staticanalysis.rules;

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

    /** A pattern searched anywhere in the host name, the risk of such an address and what it is. */
    public record HostPattern(Pattern pattern, RiskLevel risk, String description) {

        public static HostPattern of(String regex, RiskLevel risk, String description) {
            return new HostPattern(Pattern.compile(regex, Pattern.CASE_INSENSITIVE), risk, description);
        }
    }

    public static final List<HostPattern> DEFAULT = List.of(
            // Not a list of names: dpaste, pastebin, paste.ee and pastes.io are all the same thing.
            HostPattern.of("(^|\\.)d?paste", RiskLevel.HIGH, "паста-сервис"),
            HostPattern.of("(^|\\.)(hastebin|ghostbin|privatebin|rentry|justpaste)", RiskLevel.HIGH, "паста-сервис"),
            HostPattern.of("^(raw|gist)\\.githubusercontent\\.com$", RiskLevel.HIGH,
                    "раздача файлов с GitHub в обход страницы репозитория"),
            HostPattern.of("(^|\\.)(transfer\\.sh|anonfiles\\.com|file\\.io|tmpfiles\\.org|bashupload\\.com)$",
                    RiskLevel.HIGH, "анонимная файлопомойка"),
            HostPattern.of("(^|\\.)(ngrok\\.(io|app|dev)|trycloudflare\\.com|loca\\.lt|serveo\\.net)$", RiskLevel.HIGH,
                    "временный туннель к чужой машине"),
            HostPattern.of("(^|\\.)(onrender\\.com|glitch\\.me|repl\\.co|replit\\.dev)$", RiskLevel.MEDIUM,
                    "бесплатный хостинг — частый источник следующей стадии"),
            HostPattern.of("^cdn\\.discordapp\\.com$", RiskLevel.MEDIUM,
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
