/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.*;

class LinuxSandboxTest {
    private static final Path SAMPLES = Path.of(System.getProperty("jarprobe.samplesDir"));
    @TempDir Path temp;

    @Test void sandboxIsPreservedByEveryOptionCopy() {
        var options = new Scan.Options(Duration.ofSeconds(2), false, temp).withSandbox(true);
        assertTrue(options.withModrinth(true).withInstall(true).sandbox());
        assertFalse(options.withSandbox(false).sandbox());
    }

    @Test void noServerCannotFallBackToTheRunnableMainClass() throws Exception {
        Path jar = SAMPLES.resolve("fabric-mod-sample.jar");
        assertTrue(DynamicRunner.hasMainClass(jar));
        var options = new Scan.Options(Duration.ofSeconds(5), false, temp, false, false, null, temp).withSandbox(true);
        var report = Scan.run(jar, options);
        assertFalse(report.run().executed());
        assertTrue(report.run().sandbox());
        assertNotNull(report.unverified());
        assertTrue(TextReport.render(report).contains("Bubblewrap"));
        assertTrue(HtmlReport.render(report).contains("Bubblewrap"));
        assertTrue(report.dynamicOnly().isEmpty());
        try (var entries = Files.list(temp)) { assertEquals(0, entries.count()); }
    }

    @Test void staticOnlyNeverNeedsWslOrAWorkingRuntime() throws Exception {
        var options = new Scan.Options(Duration.ofSeconds(2), true, temp).withSandbox(true);
        var report = Scan.run(SAMPLES.resolve("loader-sample.jar"), options);
        assertFalse(report.run().executed());
        assertFalse(report.run().sandbox());
    }

    @Test void bootstrapDoesNotExposeHostDrivesOrAllowPartialSetup() throws Exception {
        try (var script = LinuxSandbox.class.getResourceAsStream("/jarprobe/sandbox.sh")) {
            assertNotNull(script);
            String body = new String(script.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            for (String required : new String[]{"--unshare-all", "--disable-userns", "--clearenv", "--cap-drop ALL",
                    "sha256sum --status -c", "NoNewPrivileges=yes", "TasksMax=", "MemoryMax=", "RuntimeMaxSec="})
                assertTrue(body.contains(required), required);
            assertFalse(body.contains("--ro-bind / "));
            assertFalse(body.contains("--bind /mnt"));
        }
    }
}
