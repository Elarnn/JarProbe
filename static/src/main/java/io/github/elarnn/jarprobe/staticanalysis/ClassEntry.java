package io.github.elarnn.jarprobe.staticanalysis;

import org.objectweb.asm.tree.ClassNode;

/**
 * A class from the jar under inspection.
 *
 * @param location full path including nested archives: mod.jar!/META-INF/jars/lib.jar!/a/B.class
 */
public record ClassEntry(String location, ClassNode classNode) {
}
