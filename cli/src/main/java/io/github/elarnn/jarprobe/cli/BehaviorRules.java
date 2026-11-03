package io.github.elarnn.jarprobe.cli;

import io.github.elarnn.jarprobe.core.Category;
import io.github.elarnn.jarprobe.core.Finding;
import io.github.elarnn.jarprobe.core.RiskLevel;
import io.github.elarnn.jarprobe.core.Source;
import io.github.elarnn.jarprobe.staticanalysis.rules.DeadDropHosts;
import io.github.elarnn.jarprobe.staticanalysis.rules.DeadDropHosts.HostPattern;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Findings that are not visible in a single event but are visible in the run as a whole: where the program
 * went and what it did right after. The agent records facts, these rules read the sequence of facts.
 */
final class BehaviorRules {

    /** Resolvers to which programs knock just to find out whether there is internet at all. */
    private static final Set<String> PUBLIC_DNS = Set.of("1.1.1.1", "1.0.0.1", "8.8.8.8", "8.8.4.4",
            "9.9.9.9", "149.112.112.112", "208.67.222.222", "208.67.220.220", "94.140.14.14");

    private BehaviorRules() {
    }

    static List<Finding> derive(List<Finding> dynamicFindings) {
        return derive(dynamicFindings, DeadDropHosts.DEFAULT);
    }

    /** @param deadDropHosts addresses of the next stage; the tests pass fake ones here */
    static List<Finding> derive(List<Finding> dynamicFindings, List<HostPattern> deadDropHosts) {
        List<Finding> derived = new ArrayList<>();
        Set<String> seenHosts = new LinkedHashSet<>();
        Set<String> probedResolvers = new LinkedHashSet<>();
        Finding relaunch = null;

        for (Finding finding : dynamicFindings) {
            String host = ReportSections.evidence(finding, "host=");
            if (host != null && PUBLIC_DNS.contains(host)) {
                probedResolvers.add(host + ":" + ReportSections.evidence(finding, "port="));
            }
            if (host != null && seenHosts.add(host)) {
                HostPattern match = DeadDropHosts.inHost(host, deadDropHosts);
                if (match != null) {
                    derived.add(new Finding(Source.DYNAMIC, Category.NETWORK, match.risk(),
                            finding.className(), finding.methodName(),
                            "При запуске код соединился с адресом, откуда обычно берут следующую стадию ("
                                    + match.description() + "): " + host,
                            List.of("host=" + host, "pattern=" + match.pattern().pattern(),
                                    "derived=DEAD_DROP_CONNECT")));
                }
            }
            if ("SELF_RELAUNCH".equals(ReportSections.evidence(finding, "event="))) {
                relaunch = finding;
            }
        }

        // Checking the internet and immediately starting a second JVM: that is how the next stage is prepared.
        if (relaunch != null && !probedResolvers.isEmpty()) {
            List<String> evidence = new ArrayList<>();
            probedResolvers.forEach(resolver -> evidence.add("resolver=" + resolver));
            evidence.add("relaunch=" + ReportSections.evidence(relaunch, "command="));
            evidence.add("derived=CONNECTIVITY_CHECK_BEFORE_RELAUNCH");
            derived.add(new Finding(Source.DYNAMIC, Category.PROCESS, RiskLevel.HIGH,
                    relaunch.className(), relaunch.methodName(),
                    "Проверка связи с публичным DNS (" + String.join(", ", probedResolvers)
                            + ") и самоперезапуск в новой JVM — так готовят запуск следующей стадии", evidence));
        }
        return derived;
    }
}
