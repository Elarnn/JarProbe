/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli.loader;

import io.github.elarnn.jarprobe.core.Lang;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * A set of versions a mod accepts, as written in its metadata: Maven ranges of mods.toml ([1.20.1,1.21), [47,))
 * and the semver predicates of fabric.mod.json (>=0.15.0, ~1.20.1, ^0.15, 1.20.x, an array as "or").
 * Inside it is a union of intervals. Text that cannot be read is no range at all: the parsers return nothing
 * and the caller decides that the requirement is unknown.
 */
public final class VersionRange {

    public static final VersionRange ANY = new VersionRange(List.of(Interval.ALL), "*");

    /** null bounds are open-ended. */
    record Interval(Version min, boolean minInclusive, Version max, boolean maxInclusive) {

        static final Interval ALL = new Interval(null, false, null, false);

        static Interval exactly(Version version) {
            return new Interval(version, true, version, true);
        }

        boolean contains(Version version) {
            if (min != null) {
                int c = version.compareTo(min);
                if (c < 0 || c == 0 && !minInclusive) {
                    return false;
                }
            }
            if (max != null) {
                int c = version.compareTo(max);
                return c < 0 || c == 0 && maxInclusive;
            }
            return true;
        }

        Interval and(Interval other) {
            Version low = min;
            boolean lowInclusive = minInclusive;
            if (other.min != null && (low == null || other.min.compareTo(low) > 0
                    || other.min.compareTo(low) == 0 && !other.minInclusive)) {
                low = other.min;
                lowInclusive = other.minInclusive;
            }
            Version high = max;
            boolean highInclusive = maxInclusive;
            if (other.max != null && (high == null || other.max.compareTo(high) < 0
                    || other.max.compareTo(high) == 0 && !other.maxInclusive)) {
                high = other.max;
                highInclusive = other.maxInclusive;
            }
            return new Interval(low, lowInclusive, high, highInclusive);
        }
    }

    private final List<Interval> intervals;
    private final String text;

    private VersionRange(List<Interval> intervals, String text) {
        this.intervals = intervals;
        this.text = text;
    }

    public boolean matches(Version version) {
        return intervals.stream().anyMatch(interval -> interval.contains(version));
    }

    /** Whether the mod named the oldest version it runs on. */
    boolean hasFloor() {
        return intervals.stream().allMatch(interval -> interval.min != null);
    }

    /** Whether the mod named the newest one. */
    boolean hasCeiling() {
        return intervals.stream().allMatch(interval -> interval.max != null);
    }

    /** Versions both ranges accept: a mod with two required dependencies on Minecraft needs both. */
    public VersionRange and(VersionRange other) {
        List<Interval> both = new ArrayList<>();
        for (Interval left : intervals) {
            for (Interval right : other.intervals) {
                both.add(left.and(right));
            }
        }
        return new VersionRange(both, text + Lang.t(" and ", " и ") + other.text);
    }

    /** The range as the mod wrote it. */
    @Override
    public String toString() {
        return text;
    }

    /**
     * A Maven range of mods.toml: [a,b), (a,b], [a,), (,b], [a] and their union through a comma. A bare version is
     * a Maven "recommendation" that accepts any version - Forge reads it the same way. ${...} is a placeholder
     * the mod's build forgot to fill in.
     */
    public static Optional<VersionRange> maven(String spec) {
        if (spec == null) {
            return Optional.empty();
        }
        String text = spec.strip();
        if (text.contains("${")) {
            return Optional.empty();
        }
        if (text.isEmpty() || text.equals("*")) {
            return Optional.of(new VersionRange(List.of(Interval.ALL), text.isEmpty() ? "*" : text));
        }
        if (text.charAt(0) != '[' && text.charAt(0) != '(') {
            return Version.parse(text).map(version -> new VersionRange(List.of(Interval.ALL), text));
        }
        List<Interval> intervals = new ArrayList<>();
        int i = 0;
        while (i < text.length()) {
            char open = text.charAt(i);
            if (open != '[' && open != '(') {
                return Optional.empty();
            }
            int close = i + 1;
            while (close < text.length() && text.charAt(close) != ']' && text.charAt(close) != ')') {
                close++;
            }
            if (close == text.length()) {
                return Optional.empty();
            }
            Optional<Interval> interval = mavenInterval(open, text.substring(i + 1, close), text.charAt(close));
            if (interval.isEmpty()) {
                return Optional.empty();
            }
            intervals.add(interval.get());
            i = close + 1;
            while (i < text.length() && Character.isWhitespace(text.charAt(i))) {
                i++;
            }
            if (i < text.length()) {
                if (text.charAt(i) != ',') {
                    return Optional.empty();
                }
                i++;
                while (i < text.length() && Character.isWhitespace(text.charAt(i))) {
                    i++;
                }
                if (i == text.length()) {
                    return Optional.empty();
                }
            }
        }
        return Optional.of(new VersionRange(List.copyOf(intervals), text));
    }

    private static Optional<Interval> mavenInterval(char open, String inside, char close) {
        int comma = inside.indexOf(',');
        if (comma < 0) {
            // [1.20.1] - exactly this version; (1.20.1) means nothing.
            if (open != '[' || close != ']') {
                return Optional.empty();
            }
            return Version.parse(inside).map(Interval::exactly);
        }
        String low = inside.substring(0, comma).strip();
        String high = inside.substring(comma + 1).strip();
        if (high.contains(",")) {
            return Optional.empty();
        }
        Version min = null;
        Version max = null;
        if (!low.isEmpty()) {
            Optional<Version> parsed = Version.parse(low);
            if (parsed.isEmpty()) {
                return Optional.empty();
            }
            min = parsed.get();
        }
        if (!high.isEmpty()) {
            Optional<Version> parsed = Version.parse(high);
            if (parsed.isEmpty()) {
                return Optional.empty();
            }
            max = parsed.get();
        }
        return Optional.of(new Interval(min, min != null && open == '[', max, max != null && close == ']'));
    }

    /**
     * Fabric dependency predicates: every string is a space-separated "and" (">=1.20 <1.21"), the array is an "or".
     * Supported: *, =v and a bare v (exactly), >=, >, <=, <, ~v (up to the next minor), ^v (up to the next major),
     * wildcards 1.20.x, 1.20.*, 1.X.
     */
    public static Optional<VersionRange> fabric(List<String> specs) {
        if (specs == null || specs.isEmpty()) {
            return Optional.empty();
        }
        List<Interval> intervals = new ArrayList<>();
        for (String spec : specs) {
            Optional<Interval> interval = fabricAll(spec);
            if (interval.isEmpty()) {
                return Optional.empty();
            }
            intervals.add(interval.get());
        }
        String text = specs.size() == 1 ? specs.get(0).strip() : String.join(Lang.t(" or ", " или "), specs.stream().map(String::strip).toList());
        return Optional.of(new VersionRange(List.copyOf(intervals), text));
    }

    private static Optional<Interval> fabricAll(String spec) {
        if (spec == null || spec.isBlank()) {
            return Optional.empty();
        }
        Interval result = Interval.ALL;
        for (String predicate : spec.strip().split("\\s+")) {
            Optional<Interval> interval = fabricOne(predicate);
            if (interval.isEmpty()) {
                return Optional.empty();
            }
            result = result.and(interval.get());
        }
        return Optional.of(result);
    }

    private static Optional<Interval> fabricOne(String predicate) {
        if (predicate.equals("*")) {
            return Optional.of(Interval.ALL);
        }
        String operator = "";
        for (String candidate : List.of(">=", "<=", ">", "<", "=", "~", "^")) {
            if (predicate.startsWith(candidate)) {
                operator = candidate;
                break;
            }
        }
        String rest = predicate.substring(operator.length()).strip();
        if ((operator.isEmpty() || operator.equals("=")) && isWildcard(rest)) {
            return wildcard(rest);
        }
        // Fabric uses an empty prerelease as a lower bound (e.g. >=1.21- <1.21.2-).
        if (rest.matches("[0-9]+(?:\\.[0-9]+)*-")) rest += "0";
        Optional<Version> parsed = Version.parse(rest);
        if (parsed.isEmpty()) {
            return Optional.empty();
        }
        Version v = parsed.get();
        return Optional.of(switch (operator) {
            case ">=" -> new Interval(v, true, null, false);
            case ">" -> new Interval(v, false, null, false);
            case "<=" -> new Interval(null, false, v, true);
            case "<" -> new Interval(null, false, v, false);
            case "~" -> new Interval(v, true, Version.of(v.part(0) + "." + (v.part(1) + 1)), false);
            case "^" -> new Interval(v, true, Version.of(String.valueOf(v.part(0) + 1)), false);
            default -> Interval.exactly(v);
        });
    }

    private static boolean isWildcard(String text) {
        return text.equals("x") || text.equals("X") || text.endsWith(".x") || text.endsWith(".X") || text.endsWith(".*");
    }

    /** 1.20.x: everything from 1.20 up to, not including, 1.21. */
    private static Optional<Interval> wildcard(String text) {
        if (text.equalsIgnoreCase("x")) {
            return Optional.of(Interval.ALL);
        }
        Optional<Version> prefix = Version.parse(text.substring(0, text.length() - 2));
        if (prefix.isEmpty() || prefix.get().isPreRelease()) {
            return Optional.empty();
        }
        Version low = prefix.get();
        StringBuilder next = new StringBuilder();
        for (int i = 0; i < low.size() - 1; i++) {
            next.append(low.part(i)).append('.');
        }
        next.append(low.part(low.size() - 1) + 1);
        return Optional.of(new Interval(low, true, Version.of(next.toString()), false));
    }
}
