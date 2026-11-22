package io.github.elarnn.jarprobe.cli;

import io.github.elarnn.jarprobe.cli.loader.ModLoaderDetector;
import io.github.elarnn.jarprobe.cli.loader.install.ServerInstaller;
import io.github.elarnn.jarprobe.core.Category;
import io.github.elarnn.jarprobe.core.Finding;
import io.github.elarnn.jarprobe.core.Libraries;
import io.github.elarnn.jarprobe.staticanalysis.JarScanner;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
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
import java.util.regex.Pattern;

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
     * @param dockerSandbox   stage 18: run the jar in a Docker container instead of on this machine; when Docker is
     *                        not available the jar is not run at all
     * @param dockerPullAllowed the user allowed Docker to download the official image when it is missing
     * @param virtualBox      stage 19: run the jar in a throwaway clone of this VirtualBox machine instead of on this
     *                        machine; null - not asked for. When VirtualBox is not available the jar is not run at all
     */
    public record Options(Duration timeout, boolean staticOnly, Path workRoot, boolean hideVm,
                          boolean viaServer, Path serverTemplate, Path serverTemplates,
                          boolean installServer, boolean minecraftEulaAccepted,
                          boolean dockerSandbox, boolean dockerPullAllowed, VirtualBoxSandbox.Machine virtualBox) {

        public Options {
            int modes = (viaServer ? 1 : 0) + (dockerSandbox ? 1 : 0) + (virtualBox != null ? 1 : 0);
            if (modes > 1) {
                throw new IllegalArgumentException("Запуск через сервер загрузчика, песочница Docker и песочница "
                        + "VirtualBox не сочетаются: выберите что-то одно");
            }
        }

        /** Without the VirtualBox sandbox. */
        public Options(Duration timeout, boolean staticOnly, Path workRoot, boolean hideVm,
                       boolean viaServer, Path serverTemplate, Path serverTemplates,
                       boolean installServer, boolean minecraftEulaAccepted,
                       boolean dockerSandbox, boolean dockerPullAllowed) {
            this(timeout, staticOnly, workRoot, hideVm, viaServer, serverTemplate, serverTemplates,
                    installServer, minecraftEulaAccepted, dockerSandbox, dockerPullAllowed, null);
        }

        /** Without the Docker sandbox. */
        public Options(Duration timeout, boolean staticOnly, Path workRoot, boolean hideVm,
                       boolean viaServer, Path serverTemplate, Path serverTemplates,
                       boolean installServer, boolean minecraftEulaAccepted) {
            this(timeout, staticOnly, workRoot, hideVm, viaServer, serverTemplate, serverTemplates,
                    installServer, minecraftEulaAccepted, false, false);
        }

        /** The run in the Docker sandbox (stage 18). */
        public static Options docker(Duration timeout, Path workRoot, boolean hideVm, boolean pullAllowed) {
            return new Options(timeout, false, workRoot, hideVm, false, null, null, false, false, true, pullAllowed);
        }

        /** The run in a clone of the VirtualBox machine of the user (stage 19). */
        public static Options virtualBox(Duration timeout, Path workRoot, boolean hideVm,
                                         VirtualBoxSandbox.Machine machine) {
            if (machine == null) {
                throw new IllegalArgumentException("не задана машина VirtualBox");
            }
            return new Options(timeout, false, workRoot, hideVm, false, null, null, false, false, false, false,
                    machine);
        }

        /** The same options with the download of the Docker image allowed: the dialog of the window asked the user. */
        public Options withDockerPull(boolean allowed) {
            return new Options(timeout, staticOnly, workRoot, hideVm, viaServer, serverTemplate, serverTemplates,
                    installServer, minecraftEulaAccepted, dockerSandbox, allowed, virtualBox);
        }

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
                    true, eulaAccepted, false, false);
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
        return run(target, options, progress, detail, installer, DockerSandbox.system(options.workRoot()));
    }

    /** @param docker the Docker of the sandbox; the tests pass a fake docker command */
    static ScanReport run(Path target, Options options, Consumer<Phase> progress, Consumer<String> detail,
                          ServerInstaller installer, DockerSandbox docker) throws IOException, InterruptedException {
        return run(target, options, progress, detail, installer, docker, VirtualBoxSandbox.system(options.workRoot()));
    }

    /** @param virtualBox the VirtualBox of the sandbox; the tests pass a fake VBoxManage */
    static ScanReport run(Path target, Options options, Consumer<Phase> progress, Consumer<String> detail,
                          ServerInstaller installer, DockerSandbox docker, VirtualBoxSandbox virtualBox)
            throws IOException, InterruptedException {
        progress.accept(Phase.STATIC_ANALYSIS);
        JarScanner scanner = JarScanner.withDefaultRules();
        List<Finding> staticFindings = new ArrayList<>(scanner.scan(target));

        DynamicRunner.Result result = null;
        ScanReport.ServerMode server = null;
        ScanReport.Sandbox sandbox = null;
        if (options.staticOnly()) {
            result = DynamicRunner.Result.skipped("запуск отключён флагом --static-only");
        } else if (options.dockerSandbox()) {
            // No fallback here: a sandbox that is not there never becomes a run on this machine.
            if (!DynamicRunner.hasMainClass(target)) {
                result = DynamicRunner.Result.skipped(DynamicRunner.NO_MAIN_CLASS);
            } else {
                progress.accept(Phase.DYNAMIC_RUN);
                DockerSandbox.Outcome outcome = docker.run(target, options.timeout(), options.hideVm(),
                        options.dockerPullAllowed(), detail);
                result = outcome.result();
                sandbox = outcome.sandbox();
            }
        } else if (options.virtualBox() != null) {
            // The same as with Docker: no VirtualBox, no machine, no guest - no run at all.
            if (!DynamicRunner.hasMainClass(target)) {
                result = DynamicRunner.Result.skipped(DynamicRunner.NO_MAIN_CLASS);
            } else {
                progress.accept(Phase.DYNAMIC_RUN);
                VirtualBoxSandbox.Outcome outcome = virtualBox.run(target, options.timeout(), options.hideVm(),
                        options.virtualBox(), detail);
                result = outcome.result();
                sandbox = outcome.sandbox();
            }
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
            // The note about library padding describes the jar; the classes of a server in the dumps would only distort it.
            scanner.scanClassFiles(result.dumpsDir()).stream()
                    .filter(finding -> ReportSections.evidence(finding, "bloat=") == null)
                    .forEach(staticFindings::add);
        }

        progress.accept(Phase.REPORT);
        // What is visible only in the run as a whole: where the code went and what it started right after.
        List<Finding> dynamicFindings = new ArrayList<>(result.findings());
        dynamicFindings.addAll(BehaviorRules.derive(result.findings()));

        ScanReport.Target info = new ScanReport.Target(target.toAbsolutePath().toString(), Files.size(target), sha256(target));
        ScanReport.Run run = server == null ? result.run() : result.run().withServer(server);
        if (sandbox != null) {
            run = run.withSandbox(sandbox);
        }
        // On a loader's server most of the events are the server's own start: only those with the mod on the stack count.
        Set<String> modClasses = run.ranOnServer() ? ServerNoise.classesOf(target) : null;
        return ReportBuilder.build(info, staticFindings, run, dynamicFindings,
                unverifiedMod(target, options, server, staticFindings, run.workDir()), Libraries.DEFAULT, modClasses);
    }

    /**
     * A Fabric server that got ready but never mentioned the mod's id in its log did not start the mod (a client-only
     * mod, missing dependencies): its silence proves nothing. Without a log or an id nothing is claimed.
     */
    private static ScanReport.UnverifiedMod notLoaded(ScanReport.ServerMode server, List<Finding> staticFindings,
                                                      String runDir) {
        if (runDir == null) {
            return null;
        }
        String modId = null;
        for (Finding finding : staticFindings) {
            // Only the jar's own fabric.mod.json: a nested jar has its own, and that mod is not the scanned one.
            String location = ReportSections.evidence(finding, "location=");
            if (finding.category() == Category.METADATA && finding.evidence().contains("loader=fabric")
                    && (location == null || location.indexOf("!/") == location.lastIndexOf("!/"))) {
                modId = ReportSections.evidence(finding, "id=");
                break;
            }
        }
        if (modId == null) {
            return null;
        }
        String log = null;
        for (String name : List.of("latest.log", "output.log")) {
            Path file = Path.of(runDir, name);
            try {
                if (Files.isRegularFile(file)) {
                    log = (log == null ? "" : log) + Files.readString(file, StandardCharsets.ISO_8859_1);
                }
            } catch (IOException e) {
                // An unreadable log tells nothing - the mod is not declared missing because of it.
            }
        }
        // Fabric lists the mods as "- id version" (nested ones as "\-- id version").
        if (log == null || Pattern.compile("-\\s+" + Pattern.quote(modId) + "\\s").matcher(log).find()) {
            return null;
        }
        return ScanReport.UnverifiedMod.notLoaded(server.loader(), modId);
    }

    /** A mod without Main-Class: java -jar did not execute its code, so nothing can be called "clean" based on such a run. */
    private static ScanReport.UnverifiedMod unverifiedMod(Path target, Options options, ScanReport.ServerMode server,
                                                          List<Finding> staticFindings, String runDir) throws IOException {
        if (options.staticOnly()) {
            return null;
        }
        if (server != null && !server.fellBack()) {
            // The mod ran in its own loader: only a server that never got ready leaves it unverified.
            return server.ready() ? notLoaded(server, staticFindings, runDir) : ScanReport.UnverifiedMod.serverNotReady(server.loader());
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
