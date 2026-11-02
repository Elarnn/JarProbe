package io.github.elarnn.jarprobe.cli;

import io.github.elarnn.jarprobe.cli.ScanReport.MethodCorrelation;
import io.github.elarnn.jarprobe.core.Finding;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Breakdown of the report into sections for display: shared by the HTML report and the GUI. */
public final class ReportSections {

    private ReportSections() {
    }

    /** All dynamic findings (linked and unlinked) by time from evidence time=; those without time go last. */
    public static List<Finding> timeline(ScanReport report) {
        List<Finding> dynamic = new ArrayList<>();
        for (MethodCorrelation c : report.confirmed()) {
            dynamic.addAll(c.dynamicFindings());
        }
        dynamic.addAll(report.dynamicOnly());
        dynamic.sort(Comparator.comparing(ReportSections::timeKey));
        return dynamic;
    }

    /** All static findings: first those linked to the run, then the rest. */
    public static List<Finding> staticFindings(ScanReport report) {
        List<Finding> statics = new ArrayList<>();
        for (MethodCorrelation c : report.confirmed()) {
            statics.addAll(c.staticFindings());
        }
        statics.addAll(report.staticOnly());
        return statics;
    }

    /** Value of the first evidence of the form "prefix..." without the prefix; null if there is none. */
    public static String evidence(Finding finding, String prefix) {
        return finding.evidence().stream()
                .filter(e -> e.startsWith(prefix))
                .map(e -> e.substring(prefix.length()))
                .findFirst()
                .orElse(null);
    }

    /** Call stack frames (evidence "at ...") without the "at " prefix. */
    public static List<String> stackFrames(Finding finding) {
        List<String> frames = new ArrayList<>();
        for (String e : finding.evidence()) {
            if (e.startsWith("at ")) {
                frames.add(e.substring("at ".length()));
            }
        }
        return frames;
    }

    /** Time from an ISO instant without date and zone: 2026-01-01T12:00:01.5Z -> 12:00:01.5. */
    public static String shortTime(String isoInstant) {
        int t = isoInstant.indexOf('T');
        int z = isoInstant.indexOf('Z');
        if (t >= 0 && z > t) {
            return isoInstant.substring(t + 1, z);
        }
        return isoInstant;
    }

    private static Instant timeKey(Finding finding) {
        String time = evidence(finding, "time=");
        if (time != null) {
            try {
                return Instant.parse(time);
            } catch (RuntimeException ignored) {
                // to the end
            }
        }
        return Instant.MAX;
    }
}
