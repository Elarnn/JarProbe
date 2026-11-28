/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.staticanalysis.rules;

import io.github.elarnn.jarprobe.core.Category;
import io.github.elarnn.jarprobe.core.Finding;
import io.github.elarnn.jarprobe.core.Lang;
import io.github.elarnn.jarprobe.core.RiskLevel;
import io.github.elarnn.jarprobe.staticanalysis.ClassEntry;
import io.github.elarnn.jarprobe.staticanalysis.Findings;
import io.github.elarnn.jarprobe.staticanalysis.StaticRule;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.MethodNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Signs of renaming by an obfuscator:
 * - names javac cannot produce (keywords, illegal characters) - MEDIUM;
 * - many short meaningless names (a, b, aa...) - LOW. There must be
 *   several of them and they must make up the majority: single x, y, id occur in ordinary code too.
 */
public final class ObfuscatedNamesRule implements StaticRule {

    private static final int MIN_SHORT_NAMES = 3;
    private static final int MAX_SHORT_LENGTH = 2;
    private static final Set<String> COMMON_SHORT_NAMES = Set.of(
            "x", "y", "z", "w", "id", "to", "of", "is", "on", "ok", "op", "io", "ui", "os", "db", "ip",
            "dx", "dy", "dz", "pi", "up", "no");
    private static final Set<String> JAVA_KEYWORDS = Set.of(
            "abstract", "assert", "boolean", "break", "byte", "case", "catch", "char", "class", "const",
            "continue", "default", "do", "double", "else", "enum", "extends", "final", "finally", "float",
            "for", "goto", "if", "implements", "import", "instanceof", "int", "interface", "long", "native",
            "new", "package", "private", "protected", "public", "return", "short", "static", "strictfp",
            "super", "switch", "synchronized", "this", "throw", "throws", "transient", "try", "void",
            "volatile", "while", "true", "false", "null", "_");

    @Override
    public List<Finding> checkClass(ClassEntry entry) {
        ClassNode classNode = entry.classNode();
        if (classNode.name.endsWith("module-info") || classNode.name.endsWith("package-info")) {
            return List.of();
        }
        List<String> names = declaredNames(classNode);
        boolean kotlin = isKotlin(classNode);
        List<String> impossible = names.stream().filter(name -> isImpossibleInJava(name, kotlin)).toList();
        List<String> shortNames = names.stream().filter(ObfuscatedNamesRule::isShortMeaningless).toList();

        if (!impossible.isEmpty()) {
            return List.of(finding(entry, RiskLevel.MEDIUM,
                    Lang.t("Names the Java compiler cannot produce (" + impossible.size() + ") - a sign of an obfuscator",
                            "Имена, которые не может выдать компилятор Java (" + impossible.size() + ") — признак обфускатора"),
                    impossible, names.size()));
        }
        if (shortNames.size() >= MIN_SHORT_NAMES && shortNames.size() * 2 >= names.size()) {
            return List.of(finding(entry, RiskLevel.LOW,
                    Lang.t("Most names are short and meaningless (" + shortNames.size() + " of " + names.size()
                                    + ") - looks like obfuscation",
                            "Большинство имён короткие и бессмысленные (" + shortNames.size() + " из " + names.size()
                                    + ") — похоже на обфускацию"), shortNames, names.size()));
        }
        return List.of();
    }

    /** Simple class name and the names of its members, except constructors and compiler-generated ones. */
    private static List<String> declaredNames(ClassNode classNode) {
        List<String> names = new ArrayList<>();
        String simpleName = classNode.name.substring(Math.max(classNode.name.lastIndexOf('/'), classNode.name.lastIndexOf('$')) + 1);
        if (!simpleName.chars().allMatch(Character::isDigit)) {
            names.add(simpleName);
        }
        for (MethodNode method : classNode.methods) {
            boolean generated = (method.access & (Opcodes.ACC_SYNTHETIC | Opcodes.ACC_BRIDGE)) != 0;
            if (!generated && !method.name.equals("<init>") && !method.name.equals("<clinit>")) {
                names.add(method.name);
            }
        }
        for (FieldNode field : classNode.fields) {
            if ((field.access & Opcodes.ACC_SYNTHETIC) == 0) {
                names.add(field.name);
            }
        }
        return names;
    }

    private static boolean isKotlin(ClassNode classNode) {
        return classNode.visibleAnnotations != null
                && classNode.visibleAnnotations.stream().anyMatch(annotation -> "Lkotlin/Metadata;".equals(annotation.desc));
    }

    /**
     * Kotlin puts a hyphen and a hash into the names of what takes an inline class (foo-3pm2K6s, getX-impl).
     * The JVM accepts it and javac cannot produce it, but it is the Kotlin compiler's own mangling.
     */
    private static boolean isKotlinMangled(String name) {
        int hyphen = name.indexOf('-');
        return hyphen > 0 && name.substring(0, hyphen).codePoints().allMatch(Character::isJavaIdentifierPart)
                && name.substring(hyphen + 1).chars().allMatch(c -> Character.isLetterOrDigit(c) || c == '_' || c == '-');
    }

    private static boolean isImpossibleInJava(String name, boolean kotlin) {
        if (kotlin && isKotlinMangled(name)) {
            return false;
        }
        if (name.isEmpty() || JAVA_KEYWORDS.contains(name) || !Character.isJavaIdentifierStart(name.codePointAt(0))) {
            return true;
        }
        return !name.codePoints().allMatch(Character::isJavaIdentifierPart)
                || name.codePoints().anyMatch(Character::isIdentifierIgnorable);
    }

    private static boolean isShortMeaningless(String name) {
        return name.length() <= MAX_SHORT_LENGTH && !COMMON_SHORT_NAMES.contains(name)
                && !name.chars().allMatch(Character::isDigit);
    }

    private static Finding finding(ClassEntry entry, RiskLevel risk, String description, List<String> names, int total) {
        List<String> evidence = new ArrayList<>();
        evidence.add("names=" + String.join(", ", names.stream().map(ObfuscatedNamesRule::visible).toList()));
        evidence.add("totalNames=" + total);
        return Findings.inClass(Category.OBFUSCATION, risk, entry, null, description, evidence);
    }

    /** Invisible and control characters in a name are shown as \\uXXXX so they are visible in the report. */
    private static String visible(String name) {
        StringBuilder result = new StringBuilder();
        name.codePoints().forEach(c -> {
            if (c < 0x20 || c > 0x7E) {
                result.append(String.format("\\u%04X", c));
            } else {
                result.appendCodePoint(c);
            }
        });
        return result.toString();
    }
}
