/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.elarnn.jarprobe.core.Finding;
import io.github.elarnn.jarprobe.core.Lang;
import io.github.elarnn.jarprobe.staticanalysis.JarScanner;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

/** Container entry point. The host never uses guest-supplied paths for file I/O. */
public final class SandboxWorker {
    private SandboxWorker() {}

    record Evidence(ScanReport.Run run, List<Finding> events, List<Finding> dumps,
                    ScanReport.UnverifiedMod unverified) {}

    private static void verify() throws Exception {
        for (String path : List.of("/mnt", "/home", "/root", "/run/WSL", "/init", "/sys", "/var/run/docker.sock")) {
            if (Files.exists(Path.of(path))) throw new SecurityException("Unexpected mount: " + path);
        }
        String status = Files.readString(Path.of("/proc/self/status"));
        if (!status.contains("NoNewPrivs:\t1") || !status.contains("CapEff:\t0000000000000000")
                || !status.contains("Seccomp:\t2") || !Files.getFileStore(Path.of("/input")).isReadOnly()
                || !Files.getFileStore(Path.of("/jre")).isReadOnly()
                || !Files.getFileStore(Path.of("/tmp")).type().equals("tmpfs")
                || java.net.NetworkInterface.networkInterfaces().anyMatch(n -> !n.getName().equals("lo"))) {
            throw new SecurityException("Sandbox isolation check failed");
        }
    }

    public static void main(String[] args) throws Exception {
        verify();
        if (args[0].equals("probe")) {
            System.out.print("JARPROBE-READY");
            return;
        }
        Lang.set(Lang.of(args[2]));
        Path input = Path.of("/input/target.jar");
        boolean client = "client".equals(args[1]);
        boolean server = Boolean.parseBoolean(args[1]);
        Path template = null;
        if (server) {
            try (var templates = Files.list(Path.of("/input/server"))) {
                template = templates.findFirst().orElseThrow();
            }
        }
        var options = new Scan.Options(Duration.ofSeconds(Long.parseLong(args[0])), false, null,
                server, template);
        Files.createDirectories(Path.of("/tmp/home"));
        DynamicRunner.Result result;
        ScanReport.ServerMode mode = null;
        if (client) {
            result = ClientRunner.run(input, options.timeout());
        } else if (server) {
            var outcome = new ServerRunner(null).run(input, options, phase -> {}, step -> {});
            result = outcome.result();
            mode = outcome.mode();
        } else {
            result = new DynamicRunner(null).run(input, options.timeout());
        }
        var run = result.run().withServer(mode);
        var scanner = JarScanner.withDefaultRules();
        var unverified = client ? ClientRunner.problem(run) : Scan.unverifiedMod(input, options, mode, server ? scanner.scan(input) : List.of(), run.workDir());
        if (run.executed()) {
            var modClasses = server || client ? ServerNoise.classesOf(input) : null;
            var seen = RunEvidence.collect(input, run, result.findings(), modClasses);
            run = run.observed(seen, RunEvidence.vmHidden(result.findings(), modClasses));
            if (!seen.agentReady() || !Files.isRegularFile(Path.of(run.workDir(), "events.jsonl"))) {
                unverified = new ScanReport.UnverifiedMod("JAR",
                        Lang.t("Agent startup or log could not be verified.", "Нет подтверждения запуска агента или журнала."),
                        Lang.t("Do not treat this as a clean run.", "Отсутствие событий не подтверждает безопасность."),
                        Lang.t("Incomplete observation", "Неполное наблюдение"));
            }
        }
        List<Finding> dumps = result.dumpsDir() == null ? List.of() : scanner.scanClassFiles(result.dumpsDir()).stream()
                .filter(f -> ReportSections.evidence(f, "bloat=") == null).toList();
        try (var gzip = new java.util.zip.GZIPOutputStream(java.util.Base64.getEncoder().wrap(System.out))) {
            new ObjectMapper().writeValue(gzip, new Evidence(run.inSandbox(), result.findings(), dumps, unverified));
        }
    }
}
