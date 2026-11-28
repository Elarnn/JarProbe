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
 * A version of Minecraft, a loader or Java: numeric parts and an optional pre-release (1.20.1, 47.2.0, 0.15.0-beta.2,
 * 20.4.80-beta). Build metadata after + is ignored, missing parts count as zero (1.20 == 1.20.0), and a pre-release
 * goes before its release, as in semver. Snapshots like 23w45a are not versions here: they parse to nothing.
 */
public final class Version implements Comparable<Version> {

    private final List<Integer> parts;
    private final String preRelease;
    private final String text;

    private Version(List<Integer> parts, String preRelease, String text) {
        this.parts = parts;
        this.preRelease = preRelease;
        this.text = text;
    }

    public static Optional<Version> parse(String text) {
        if (text == null) {
            return Optional.empty();
        }
        String rest = text.strip();
        int plus = rest.indexOf('+');
        if (plus >= 0) {
            rest = rest.substring(0, plus);
        }
        String pre = null;
        int dash = rest.indexOf('-');
        if (dash >= 0) {
            pre = rest.substring(dash + 1);
            rest = rest.substring(0, dash);
            if (pre.isEmpty()) {
                return Optional.empty();
            }
        }
        if (rest.isEmpty()) {
            return Optional.empty();
        }
        List<Integer> parts = new ArrayList<>();
        for (String part : rest.split("\\.", -1)) {
            if (part.isEmpty() || part.length() > 9 || !part.chars().allMatch(Character::isDigit)) {
                return Optional.empty();
            }
            parts.add(Integer.parseInt(part));
        }
        return Optional.of(new Version(List.copyOf(parts), pre, text.strip()));
    }

    /** For text known to be a version: built-in tables and tests. */
    public static Version of(String text) {
        return parse(text).orElseThrow(() -> new IllegalArgumentException(Lang.t("not a version: ", "не версия: ") + text));
    }

    /** The numeric part with the given index, 0 if there is none. */
    public int part(int index) {
        return index < parts.size() ? parts.get(index) : 0;
    }

    /** How many numeric parts were written. */
    int size() {
        return parts.size();
    }

    boolean isPreRelease() {
        return preRelease != null;
    }

    /** The version as written, without build metadata stripped: it goes into the report. */
    @Override
    public String toString() {
        return text;
    }

    @Override
    public int compareTo(Version other) {
        for (int i = 0; i < Math.max(parts.size(), other.parts.size()); i++) {
            int byPart = Integer.compare(part(i), other.part(i));
            if (byPart != 0) {
                return byPart;
            }
        }
        if (preRelease == null || other.preRelease == null) {
            return preRelease == null ? (other.preRelease == null ? 0 : 1) : -1;
        }
        return comparePreRelease(preRelease, other.preRelease);
    }

    /** Semver: identifiers left to right, numbers by value and below words, a shorter list first. */
    private static int comparePreRelease(String a, String b) {
        String[] left = a.split("\\.");
        String[] right = b.split("\\.");
        for (int i = 0; i < Math.min(left.length, right.length); i++) {
            boolean leftNumber = !left[i].isEmpty() && left[i].chars().allMatch(Character::isDigit);
            boolean rightNumber = !right[i].isEmpty() && right[i].chars().allMatch(Character::isDigit);
            int result;
            if (leftNumber && rightNumber) {
                result = Long.compare(Long.parseLong(left[i]), Long.parseLong(right[i]));
            } else if (leftNumber || rightNumber) {
                result = leftNumber ? -1 : 1;
            } else {
                result = left[i].compareTo(right[i]);
            }
            if (result != 0) {
                return result;
            }
        }
        return Integer.compare(left.length, right.length);
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof Version version && compareTo(version) == 0;
    }

    @Override
    public int hashCode() {
        // Equal versions may differ in trailing zeros: 1.20 and 1.20.0.
        int end = parts.size();
        while (end > 0 && parts.get(end - 1) == 0) {
            end--;
        }
        return parts.subList(0, end).hashCode() * 31 + (preRelease == null ? 0 : preRelease.hashCode());
    }
}
