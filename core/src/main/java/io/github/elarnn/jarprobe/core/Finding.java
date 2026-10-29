package io.github.elarnn.jarprobe.core;

import java.util.List;
import java.util.Objects;

/**
 * A scanner finding - a shared format for static and dynamic analysis.
 * Findings of the two analyses are linked to each other by the className + methodName pair.
 *
 * @param className  class of the inspected code, binary name with dots (com.example.Outer$Inner); null if unknown
 * @param methodName method name without the descriptor; null if unknown
 * @param evidence   evidence: lines of the form "key=value" and stack frames of the form "at ..."
 */
public record Finding(
        Source source,
        Category category,
        RiskLevel risk,
        String className,
        String methodName,
        String description,
        List<String> evidence) {

    public Finding {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(category, "category");
        Objects.requireNonNull(risk, "risk");
        Objects.requireNonNull(description, "description");
        evidence = evidence == null ? List.of() : List.copyOf(evidence);
    }
}
