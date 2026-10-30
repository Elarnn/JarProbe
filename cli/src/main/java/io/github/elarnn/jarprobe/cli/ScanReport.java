package io.github.elarnn.jarprobe.cli;

import io.github.elarnn.jarprobe.core.Finding;
import io.github.elarnn.jarprobe.core.RiskLevel;

import java.util.List;
import java.util.Map;

/**
 * Final scan report: the same object is printed as text and saved as JSON.
 *
 * @param confirmed   methods where static analysis found suspicious code and the run showed behavior in them
 * @param staticOnly  static findings that did not show up in the run or do not belong to a method
 * @param dynamicOnly behavior during the run that is not linked to any static finding
 * @param metadata    mod information (fabric.mod.json, mods.toml)
 * @param totals      number of all findings by original risk level
 */
public record ScanReport(
        Target target,
        Verdict verdict,
        List<String> reasons,
        Run run,
        List<MethodCorrelation> confirmed,
        List<Finding> staticOnly,
        List<Finding> dynamicOnly,
        List<Finding> metadata,
        Map<RiskLevel, Long> totals) {

    public record Target(String path, long sizeBytes, String sha256) {
    }

    /**
     * @param executed whether the jar was run; if not, the reason is in skippedReason
     * @param exitCode exit code; null if there was no run or it was interrupted by the timeout
     * @param workDir  run folder: agent events, program output, class dumps
     */
    public record Run(boolean executed, String skippedReason, Integer exitCode, boolean timedOut,
                      long durationMillis, String workDir) {
    }

    /** Static and dynamic findings in one method; risk takes confirmation by the run into account. */
    public record MethodCorrelation(String className, String methodName, RiskLevel risk,
                                    List<Finding> staticFindings, List<Finding> dynamicFindings) {
    }
}
