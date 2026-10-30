package io.github.elarnn.jarprobe.cli;

import io.github.elarnn.jarprobe.core.Finding;
import io.github.elarnn.jarprobe.staticanalysis.JarScanner;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

/** Full jar scan: static analysis, run under the agent, static analysis of dumps, correlation and verdict. */
final class Scan {

    /** @param workRoot where to create the run folder; null - the system temp folder */
    record Options(Duration timeout, boolean staticOnly, Path workRoot) {
    }

    private Scan() {
    }

    static ScanReport run(Path target, Options options) throws IOException, InterruptedException {
        JarScanner scanner = JarScanner.withDefaultRules();
        List<Finding> staticFindings = new ArrayList<>(scanner.scan(target));

        DynamicRunner.Result result = options.staticOnly()
                ? DynamicRunner.Result.skipped("запуск отключён флагом --static-only")
                : new DynamicRunner(options.workRoot()).run(target, options.timeout());
        // Classes defined at runtime are not in the jar itself - they are visible only in the agent's dumps.
        if (result.dumpsDir() != null) {
            staticFindings.addAll(scanner.scanClassFiles(result.dumpsDir()));
        }

        ScanReport.Target info = new ScanReport.Target(target.toAbsolutePath().toString(), Files.size(target), sha256(target));
        return ReportBuilder.build(info, staticFindings, result.run(), result.findings());
    }

    private static String sha256(Path file) throws IOException {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 есть в любой JVM", e);
        }
        try (InputStream in = Files.newInputStream(file)) {
            byte[] buffer = new byte[64 * 1024];
            for (int read = in.read(buffer); read > 0; read = in.read(buffer)) {
                digest.update(buffer, 0, read);
            }
        }
        return HexFormat.of().formatHex(digest.digest());
    }
}
