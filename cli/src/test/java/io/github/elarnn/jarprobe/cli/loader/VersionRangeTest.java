/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli.loader;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Stage 17b: the version ranges of mods.toml and fabric.mod.json, without a dependency on Maven or Fabric. */
class VersionRangeTest {

    @Test
    void versionsCompareByNumbersAndPutPreReleasesFirst() {
        assertTrue(v("1.20.1").compareTo(v("1.20")) > 0);
        assertTrue(v("1.20.10").compareTo(v("1.20.9")) > 0);
        assertEquals(v("1.20"), v("1.20.0"));
        assertEquals(v("1.20").hashCode(), v("1.20.0").hashCode());
        assertTrue(v("0.15.0-beta.2").compareTo(v("0.15.0")) < 0);
        assertTrue(v("0.15.0-beta.2").compareTo(v("0.15.0-beta.10")) < 0);
        assertTrue(v("0.15.0-alpha").compareTo(v("0.15.0-beta")) < 0);
        assertEquals(v("0.15.11"), v("0.15.11+build.7"));
        assertTrue(Version.parse("23w45a").isEmpty(), "снапшот — не версия");
        assertTrue(Version.parse("").isEmpty());
        assertTrue(Version.parse("1..2").isEmpty());
    }

    @Test
    void mavenRanges() {
        VersionRange range = maven("[1.20.1,1.21)");
        assertTrue(range.matches(v("1.20.1")));
        assertTrue(range.matches(v("1.20.6")));
        assertFalse(range.matches(v("1.21")));
        assertFalse(range.matches(v("1.20")));

        VersionRange open = maven("[47,)");
        assertTrue(open.matches(v("47.2.0")));
        assertTrue(open.matches(v("52.0.1")));
        assertFalse(open.matches(v("46.0.14")));

        VersionRange exclusive = maven("(1.19,1.20.1]");
        assertFalse(exclusive.matches(v("1.19")));
        assertTrue(exclusive.matches(v("1.19.4")));
        assertTrue(exclusive.matches(v("1.20.1")));

        VersionRange upTo = maven("(,1.20.1]");
        assertTrue(upTo.matches(v("1.12.2")));
        assertFalse(upTo.matches(v("1.20.2")));

        VersionRange exact = maven("[1.20.1]");
        assertTrue(exact.matches(v("1.20.1")));
        assertFalse(exact.matches(v("1.20.2")));

        VersionRange union = maven("[1.19.2,1.19.3), [1.20.1,1.20.2)");
        assertTrue(union.matches(v("1.19.2")));
        assertTrue(union.matches(v("1.20.1")));
        assertFalse(union.matches(v("1.19.4")));
    }

    @Test
    void aBareMavenVersionIsOnlyARecommendation() {
        // Forge reads versionRange="1.20.1" as "any version, 1.20.1 recommended".
        assertTrue(maven("1.20.1").matches(v("1.21")));
        assertTrue(maven("").matches(v("1.21")));
    }

    @Test
    void unreadableMavenRangesAreUnknown() {
        assertTrue(VersionRange.maven("${minecraft_version_range}").isEmpty());
        assertTrue(VersionRange.maven("[1.20.1,1.21").isEmpty());
        assertTrue(VersionRange.maven("[abc,)").isEmpty());
        assertTrue(VersionRange.maven("(1.20.1)").isEmpty());
        assertTrue(VersionRange.maven("[1.20,1.21) x").isEmpty());
    }

    @Test
    void fabricComparisonsAndTheirConjunction() {
        VersionRange range = fabric(">=1.20 <1.21");
        assertTrue(range.matches(v("1.20")));
        assertTrue(range.matches(v("1.20.6")));
        assertFalse(range.matches(v("1.21")));
        assertFalse(range.matches(v("1.19.4")));

        assertTrue(fabric(">0.15.0").matches(v("0.15.1")));
        assertFalse(fabric(">0.15.0").matches(v("0.15.0")));
        assertTrue(fabric("<=1.20.1").matches(v("1.20.1")));
        assertFalse(fabric("<=1.20.1").matches(v("1.20.2")));
        assertTrue(fabric("*").matches(v("1.8.9")));
    }

    @Test
    void fabricExactVersions() {
        assertTrue(fabric("1.20.1").matches(v("1.20.1")));
        assertFalse(fabric("1.20.1").matches(v("1.20.2")));
        assertTrue(fabric("=1.20.1").matches(v("1.20.1")));
        assertFalse(fabric("=1.20.1").matches(v("1.20")));
    }

    @Test
    void fabricTildeAndCaret() {
        VersionRange tilde = fabric("~1.20.1");
        assertTrue(tilde.matches(v("1.20.1")));
        assertTrue(tilde.matches(v("1.20.6")));
        assertFalse(tilde.matches(v("1.21")));
        assertFalse(tilde.matches(v("1.20")));

        // Fabric's ^ keeps the major, even when it is 0.
        VersionRange caret = fabric("^0.15.0");
        assertTrue(caret.matches(v("0.16.9")));
        assertFalse(caret.matches(v("1.0.0")));
        assertFalse(caret.matches(v("0.14.25")));
    }

    @Test
    void fabricWildcards() {
        VersionRange minor = fabric("1.20.x");
        assertTrue(minor.matches(v("1.20")));
        assertTrue(minor.matches(v("1.20.4")));
        assertFalse(minor.matches(v("1.21")));
        assertTrue(fabric("1.20.*").matches(v("1.20.1")));
        assertTrue(fabric("1.X").matches(v("1.21.1")));
        assertFalse(fabric("1.x").matches(v("2.0")));
        assertTrue(fabric("x").matches(v("26.1")));
    }

    @Test
    void aFabricArrayIsAnOr() {
        VersionRange range = VersionRange.fabric(List.of("1.20.1", "~1.21")).orElseThrow();
        assertTrue(range.matches(v("1.20.1")));
        assertTrue(range.matches(v("1.21.1")));
        assertFalse(range.matches(v("1.20.4")));
        assertEquals("1.20.1 или ~1.21", range.toString());
    }

    @Test
    void unreadableFabricPredicatesAreUnknown() {
        assertTrue(VersionRange.fabric(List.of("1.20-alpha.23.10.a <x")).isEmpty());
        assertTrue(VersionRange.fabric(List.of("23w45a")).isEmpty());
        assertTrue(VersionRange.fabric(List.of()).isEmpty());
        assertTrue(VersionRange.fabric(List.of("1.20.1", "snapshot")).isEmpty(), "одна непонятная ветка — весь диапазон неизвестен");
    }

    @Test
    void rangesIntersect() {
        VersionRange both = maven("[1.20,1.21)").and(maven("[1.20.4,)"));
        assertTrue(both.matches(v("1.20.4")));
        assertFalse(both.matches(v("1.20.1")));
        assertFalse(both.matches(v("1.21")));
    }

    private static Version v(String text) {
        return Version.of(text);
    }

    private static VersionRange maven(String spec) {
        return VersionRange.maven(spec).orElseThrow(() -> new AssertionError("не разобран: " + spec));
    }

    private static VersionRange fabric(String spec) {
        return VersionRange.fabric(List.of(spec)).orElseThrow(() -> new AssertionError("не разобран: " + spec));
    }
}
