package io.github.elarnn.jarprobe.core;

/** Kind of suspicious behavior. */
public enum Category {
    NETWORK,
    FILE,
    PROCESS,
    CLASS_LOADING,
    REFLECTION,
    OBFUSCATION,
    /** Information about the jar itself: Fabric/Forge mod metadata, entry points. */
    METADATA
}
