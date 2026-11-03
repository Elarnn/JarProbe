package io.github.elarnn.jarprobe.cli;

import io.github.elarnn.jarprobe.cli.loader.ModLoaderDetector;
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
import java.util.function.Consumer;

/**
 * Full jar scan: static analysis, run under the agent, static analysis of dumps, correlation and verdict.
 * A single entry point for the CLI and the GUI.
 */
public final class Scan {

    public static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(20);

    /**
     * @param workRoot where to create the run folder; null - the system temp folder
     * @param hideVm   stage 13: the agent gives the program neutral os.name, java.vm.name and java.vm.vendor, so a virtual
     *                 machine check does not stop it. Off by default: the option changes the environment the program observes
     */
    public record Options(Duration timeout, boolean staticOnly, Path workRoot, boolean hideVm) {

        /** Without hiding the virtual machine: the default. */
        public Options(Duration timeout, boolean staticOnly, Path workRoot) {
            this(timeout, staticOnly, workRoot, false);
        }
    }

    /** Scan steps in order - for progress indication. */
    public enum Phase {
        STATIC_ANALYSIS,
        DYNAMIC_RUN,
        DUMPS_ANALYSIS,
        REPORT
    }

    private Scan() {
    }

    public static ScanReport run(Path target, Options options) throws IOException, InterruptedException {
        return run(target, options, phase -> {
        });
    }

    /**
     * @param progress receives each step started, in the scan thread; skipped steps
     *                 (the run with staticOnly, dumps without a run) are not reported.
     *                 Interrupting the thread stops the launched jar and throws InterruptedException.
     */
    public static ScanReport run(Path target, Options options, Consumer<Phase> progress)
            throws IOException, InterruptedException {
        progress.accept(Phase.STATIC_ANALYSIS);
        JarScanner scanner = JarScanner.withDefaultRules();
        List<Finding> staticFindings = new ArrayList<>(scanner.scan(target));

        DynamicRunner.Result result;
        if (options.staticOnly()) {
            result = DynamicRunner.Result.skipped("запуск отключён флагом --static-only");
        } else {
            progress.accept(Phase.DYNAMIC_RUN);
            result = new DynamicRunner(options.workRoot()).run(target, options.timeout(), 0, options.hideVm());
        }
        // Classes defined at runtime are not in the jar itself - they are visible only in the agent's dumps.
        if (result.dumpsDir() != null) {
            progress.accept(Phase.DUMPS_ANALYSIS);
            staticFindings.addAll(scanner.scanClassFiles(result.dumpsDir()));
        }

        progress.accept(Phase.REPORT);
        // What is visible only in the run as a whole: where the code went and what it started right after.
        List<Finding> dynamicFindings = new ArrayList<>(result.findings());
        dynamicFindings.addAll(BehaviorRules.derive(result.findings()));

        ScanReport.Target info = new ScanReport.Target(target.toAbsolutePath().toString(), Files.size(target), sha256(target));
        return ReportBuilder.build(info, staticFindings, result.run(), dynamicFindings,
                unverifiedMod(target, options));
    }

    /** A mod without Main-Class: java -jar did not execute its code, so nothing can be called "clean" based on such a run. */
    private static ScanReport.UnverifiedMod unverifiedMod(Path target, Options options) throws IOException {
        if (options.staticOnly() || DynamicRunner.hasMainClass(target)) {
            return null;
        }
        return ModLoaderDetector.describe(target).map(ScanReport.UnverifiedMod::of).orElse(null);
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
