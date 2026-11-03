package io.github.elarnn.jarprobe.core;

/** Kind of suspicious behavior. */
public enum Category {
    NETWORK,
    FILE,
    PROCESS,
    CLASS_LOADING,
    REFLECTION,
    OBFUSCATION,
    /** Analysis evasion: checks for a virtual machine or analysis tools before doing the real work. */
    ANALYSIS_EVASION,
    /** Information about the jar itself: Fabric/Forge mod metadata, entry points. */
    METADATA
}
