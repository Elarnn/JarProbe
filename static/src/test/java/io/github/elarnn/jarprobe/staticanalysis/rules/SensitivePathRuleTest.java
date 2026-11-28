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
import io.github.elarnn.jarprobe.core.RiskLevel;
import io.github.elarnn.jarprobe.staticanalysis.JarScanner;
import io.github.elarnn.jarprobe.staticanalysis.fixtures.FakeSensitivePaths;
import io.github.elarnn.jarprobe.staticanalysis.fixtures.Fixtures;
import io.github.elarnn.jarprobe.staticanalysis.rules.SensitivePathRule.PathPattern;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Sensitive path patterns are tested only on fake paths supplied through the
 * rule configuration: real paths to Discord, browser data, etc. are not used in the tests.
 */
class SensitivePathRuleTest {

    @Test
    void configuredPatternMatchesFakePathBuiltByConcatenation() {
        SensitivePathRule rule = new SensitivePathRule(List.of(
                PathPattern.of("jarprobe-fake-app[\\\\/]+Local Storage", "фейковое хранилище токенов")));

        List<Finding> findings = rule.checkClass(Fixtures.entry(FakeSensitivePaths.class));

        assertEquals(1, findings.size(), findings.toString());
        Finding finding = findings.get(0);
        assertEquals(Category.FILE, finding.category());
        assertEquals(RiskLevel.HIGH, finding.risk());
        assertEquals("tokensPath", finding.methodName());
        assertTrue(finding.description().endsWith("фейковое хранилище токенов"), finding.description());
    }

    @Test
    void configuredPatternMatchesFakeAccountsFileInSample() throws IOException {
        Path sample = Path.of(System.getProperty("jarprobe.samplesDir"), "file-sample.jar");
        JarScanner scanner = new JarScanner(List.of(new SensitivePathRule(List.of(
                PathPattern.of("^accounts\\.json$", "фейковый файл аккаунтов")))));

        List<Finding> findings = scanner.scan(sample);

        assertEquals(1, findings.size(), findings.toString());
        assertEquals("io.github.elarnn.jarprobe.samples.file.FileSample", findings.get(0).className());
        assertEquals("main", findings.get(0).methodName());
    }

    @Test
    void defaultPatternsIgnoreFakeAndOrdinaryPaths() {
        assertTrue(new SensitivePathRule().checkClass(Fixtures.entry(FakeSensitivePaths.class)).isEmpty());
    }
}
