package io.github.elarnn.jarprobe.staticanalysis;

/**
 * A class ASM could not parse. There is no bytecode to look at, so the rules get only the strings
 * the tolerant constant-pool reader recovered; the class and method names stay unknown and the findings
 * point at the file itself.
 *
 * @param location full path including nested archives: mod.jar!/a/B.class
 * @param error    what ASM reported, kept for the report
 */
public record BrokenClassEntry(String location, String error, ConstantPool pool) {
}
