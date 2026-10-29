package io.github.elarnn.jarprobe.staticanalysis;

import io.github.elarnn.jarprobe.core.Finding;

import java.util.List;

/**
 * A static analysis rule. The scanner calls checkClass for every class and checkResource
 * for every other file inside the jar, including nested jars. A rule overrides only
 * what it needs; to add a rule it is enough to implement the interface and add it to DefaultRules.
 */
public interface StaticRule {

    default List<Finding> checkClass(ClassEntry entry) {
        return List.of();
    }

    default List<Finding> checkResource(ResourceEntry entry) {
        return List.of();
    }
}
