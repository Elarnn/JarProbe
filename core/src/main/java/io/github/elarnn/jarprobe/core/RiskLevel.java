package io.github.elarnn.jarprobe.core;

/** Risk level of a finding, in ascending order. */
public enum RiskLevel {
    /** Not a threat but reference information (for example, mod metadata). */
    INFO,
    LOW,
    MEDIUM,
    HIGH,
    CRITICAL
}
