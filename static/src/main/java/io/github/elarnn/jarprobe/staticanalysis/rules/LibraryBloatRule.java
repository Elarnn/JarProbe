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
import io.github.elarnn.jarprobe.core.Libraries;
import io.github.elarnn.jarprobe.core.Libraries.Library;
import io.github.elarnn.jarprobe.core.RiskLevel;
import io.github.elarnn.jarprobe.core.Source;
import io.github.elarnn.jarprobe.staticanalysis.ClassEntry;
import io.github.elarnn.jarprobe.staticanalysis.Findings;
import io.github.elarnn.jarprobe.staticanalysis.StaticRule;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * How much of the jar is somebody else's code. Padding an archive with whole libraries is a cheap way to
 * work against heuristics: a handful of own classes gets lost among thousands of foreign ones, and any
 * "share of suspicious classes" stops meaning anything. This is not an accusation - a Kotlin mod really
 * does carry the standard library - so the finding is a note at INFO level with the numbers.
 */
public final class LibraryBloatRule implements StaticRule {

    /** On a small jar the share means nothing: ten classes of which eight are a library is normal. */
    static final int MIN_CLASSES = 200;

    /** The share of foreign classes at which the jar is library code with additions rather than a mod. */
    static final double MIN_SHARE = 0.7;

    /**
     * If one library is practically the whole archive, the archive is that library (or a mod that goes by
     * its package name, like Xaero's minimap), not a mod with a library added. Nothing is hidden for it.
     */
    static final double MIN_SELF_SHARE = 0.95;

    /** Fewer classes than this say nothing about what the archive is. */
    static final int MIN_SELF_CLASSES = 20;

    private static final int MAX_LISTED = 5;

    private final List<Library> libraries;
    private final Map<String, Integer> byLibrary = new LinkedHashMap<>();
    private int total;

    public LibraryBloatRule() {
        this(Libraries.DEFAULT);
    }

    /** @param libraries packages that are not the jar's own; the tests pass their own list */
    public LibraryBloatRule(List<Library> libraries) {
        this.libraries = List.copyOf(libraries);
    }

    @Override
    public List<Finding> checkClass(ClassEntry entry) {
        total++;
        Library library = Libraries.of(Findings.className(entry.classNode()), libraries);
        if (library != null) {
            byLibrary.merge(library.name(), 1, Integer::sum);
        }
        return List.of();
    }

    @Override
    public List<Finding> finish() {
        int libraryClasses = byLibrary.values().stream().mapToInt(Integer::intValue).sum();
        int counted = total;
        List<Map.Entry<String, Integer>> top = byLibrary.entrySet().stream()
                .sorted(Map.Entry.<String, Integer>comparingByValue(Comparator.reverseOrder()))
                .limit(MAX_LISTED)
                .toList();
        byLibrary.clear();
        total = 0;

        String self = counted >= MIN_SELF_CLASSES && !top.isEmpty() && top.get(0).getValue() >= counted * MIN_SELF_SHARE
                ? top.get(0).getKey() : null;
        if (self == null && (counted < MIN_CLASSES || libraryClasses < counted * MIN_SHARE)) {
            return List.of();
        }
        List<String> evidence = new ArrayList<>();
        evidence.add("bloat=" + Lang.t("library classes", "библиотечные классы"));
        evidence.add("libraryClasses=" + libraryClasses);
        evidence.add("totalClasses=" + counted);
        top.forEach(entry -> evidence.add("library=" + entry.getKey() + ": " + entry.getValue()));
        if (self != null) {
            evidence.add("self=" + self);
            return List.of(new Finding(Source.STATIC, Category.OBFUSCATION, RiskLevel.INFO, null, null,
                    Lang.t("The whole jar is the package \"" + self + "\" (" + counted + " classes): this is \""
                                    + self + "\" itself, not someone else's library inside a mod - its findings are not folded",
                            "Jar целиком состоит из пакета «" + self + "» (" + counted + " классов): это сам «" + self
                                    + "», а не чужая библиотека внутри мода — его находки не сворачиваются"), evidence));
        }
        return List.of(new Finding(Source.STATIC, Category.OBFUSCATION, RiskLevel.INFO, null, null,
                Lang.t(libraryClasses + " of the " + counted + " classes of the jar belong to known libraries - "
                                + "there is little own code in the archive, and a few own classes are easy to lose among "
                                + "the others",
                        "Из " + counted + " классов jar " + libraryClasses + " принадлежат известным библиотекам — "
                                + "своего кода в архиве мало, и среди чужих классов легко потерять несколько своих"),
                evidence));
    }
}
