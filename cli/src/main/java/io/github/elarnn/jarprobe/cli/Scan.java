package io.github.elarnn.jarprobe.cli;

import io.github.elarnn.jarprobe.cli.loader.ModLoaderDetector;
import io.github.elarnn.jarprobe.cli.loader.install.ServerInstaller;
import io.github.elarnn.jarprobe.core.Finding;
import io.github.elarnn.jarprobe.core.Libraries;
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
import java.util.Set;
import java.util.function.Consumer;

/**
 * Full jar scan: static analysis, run under the agent, static analysis of dumps, correlation and verdict.
 * A single entry point for the CLI and the GUI.
 */
public final class Scan {

    public static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(20);

    /** A real server takes from half a minute to a few minutes to start; the run ends earlier once it is ready. */
    public static final Duration DEFAULT_SERVER_TIMEOUT = Duration.ofMinutes(5);

    /**
     * @param workRoot where to create the run folder; null - the system temp folder
     * @param hideVm   stage 13: the agent gives the program neutral os.name, java.vm.name and java.vm.vendor, so a virtual
     *                 machine check does not stop it. Off by default: the option changes the environment the program observes
     * @param viaServer      stage 17: run the mod inside a copy of a loader server instead of java -jar
     * @param serverTemplate  the prepared server folder for viaServer; null - take one from the library
     * @param serverTemplates stage 17b: the library of templates; null - ~/.jarprobe/servers
     * @param installServer   stage 17c: when nothing in the library fits, download the official installer of the
     *                        loader and install the server; off by default - without it JarProbe downloads nothing
     * @param minecraftEulaAccepted the user accepted the Minecraft EULA themselves (the checkbox of the dialog,
     *                        --accept-minecraft-eula in the CLI). Without it nothing is downloaded and no eula.txt
     *                        is created: JarProbe never accepts the licence on their behalf
     */
    public record Options(Duration timeout, boolean staticOnly, Path workRoot, boolean hideVm,
                          boolean viaServer, Path serverTemplate, Path serverTemplates,
                          boolean installServer, boolean minecraftEulaAccepted) {

        /** The server run from a prepared library, without the automatic install. */
        public Options(Duration timeout, boolean staticOnly, Path workRoot, boolean hideVm,
                       boolean viaServer, Path serverTemplate, Path serverTemplates) {
            this(timeout, staticOnly, workRoot, hideVm, viaServer, serverTemplate, serverTemplates, false, false);
        }

        /** The server run with an explicit template or the default library. */
        public Options(Duration timeout, boolean staticOnly, Path workRoot, boolean hideVm,
                       boolean viaServer, Path serverTemplate) {
            this(timeout, staticOnly, workRoot, hideVm, viaServer, serverTemplate, null);
        }

        /** The same options with the automatic install allowed: the dialog of the window asked the user. */
        public Options withInstall(boolean eulaAccepted) {
            return new Options(timeout, staticOnly, workRoot, hideVm, true, serverTemplate, serverTemplates,
                    true, eulaAccepted);
        }

        /** Without hiding the virtual machine: the default. */
        public Options(Duration timeout, boolean staticOnly, Path workRoot) {
            this(timeout, staticOnly, workRoot, false);
        }

        /** The ordinary run with java -jar: the default mode. */
        public Options(Duration timeout, boolean staticOnly, Path workRoot, boolean hideVm) {
            this(timeout, staticOnly, workRoot, hideVm, false, null);
        }
    }

    /** Scan steps in order - for progress indication. */
    public enum Phase {
        STATIC_ANALYSIS,
        /** Stage 17c: only with installServer, and only while the server is really being installed. */
        SERVER_INSTALL,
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
        return run(target, options, progress, detail -> {
        });
    }

    /**
     * @param detail what is happening inside a long step, in the words of the report: so far the installation
     *               of a server (stage 17c), where the download and the official installer take minutes
     */
    public static ScanReport run(Path target, Options options, Consumer<Phase> progress, Consumer<String> detail)
            throws IOException, InterruptedException {
        return run(target, options, progress, detail, ServerInstaller.official());
    }

    /** @param installer the source of server templates; the tests pass one that downloads from localhost */
    static ScanReport run(Path target, Options options, Consumer<Phase> progress, Consumer<String> detail,
                          ServerInstaller installer) throws IOException, InterruptedException {
        progress.accept(Phase.STATIC_ANALYSIS);
        JarScanner scanner = JarScanner.withDefaultRules();
        List<Finding> staticFindings = new ArrayList<>(scanner.scan(target));

        DynamicRunner.Result result = null;
        ScanReport.ServerMode server = null;
        if (options.staticOnly()) {
            result = DynamicRunner.Result.skipped("запуск отключён флагом --static-only");
        } else {
            if (options.viaServer()) {
                try {
                    // The server runner reports its own steps: the install (17c) comes before the run.
                    ServerRunner.Outcome outcome = new ServerRunner(options.workRoot(), installer)
                            .run(target, options, progress, detail);
                    result = outcome.result();
                    server = outcome.mode();
                } catch (ServerRunner.Unavailable e) {
                    // Any failure falls back to the ordinary run, and the report says so: a mod that never ran is not clean.
                    server = ScanReport.ServerMode.fallback(
                            options.serverTemplate() == null ? null : options.serverTemplate().toString(),
                            e.getMessage(), e.officialSite());
                }
            }
            if (result == null) {
                progress.accept(Phase.DYNAMIC_RUN);
                result = new DynamicRunner(options.workRoot()).run(target, options.timeout(), 0, options.hideVm());
            }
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
        ScanReport.Run run = server == null ? result.run() : result.run().withServer(server);
        // On a loader's server most of the events are the server's own start: only those with the mod on the stack count.
        Set<String> modClasses = run.ranOnServer() ? ServerNoise.classesOf(target) : null;
        return ReportBuilder.build(info, staticFindings, run, dynamicFindings,
                unverifiedMod(target, options, server), Libraries.DEFAULT, modClasses);
    }

    /** A mod without Main-Class: java -jar did not execute its code, so nothing can be called "clean" based on such a run. */
    private static ScanReport.UnverifiedMod unverifiedMod(Path target, Options options, ScanReport.ServerMode server)
            throws IOException {
        if (options.staticOnly()) {
            return null;
        }
        if (server != null && !server.fellBack()) {
            // The mod ran in its own loader: only a server that never got ready leaves it unverified.
            return server.ready() ? null : ScanReport.UnverifiedMod.serverNotReady(server.loader());
        }
        if (DynamicRunner.hasMainClass(target)) {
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
