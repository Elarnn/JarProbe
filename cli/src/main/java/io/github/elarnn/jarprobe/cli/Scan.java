/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli;

import io.github.elarnn.jarprobe.cli.loader.ModLoaderDetector;
import io.github.elarnn.jarprobe.cli.loader.ServerMod;
import io.github.elarnn.jarprobe.cli.loader.install.ServerInstaller;
import io.github.elarnn.jarprobe.cli.loader.install.InstallPlan;
import io.github.elarnn.jarprobe.cli.loader.install.SandboxFabric;
import io.github.elarnn.jarprobe.core.Category;
import io.github.elarnn.jarprobe.core.Finding;
import io.github.elarnn.jarprobe.core.Lang;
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
     * @param viaServer      stage 17: run the mod inside a copy of a loader server instead of java -jar
     * @param serverTemplate  the prepared server folder for viaServer; null - take one from the library
     * @param serverTemplates stage 17b: the library of templates; null - ~/.jarprobe/servers
     * @param installServer   stage 17c: when nothing in the library fits, download the official installer of the
     *                        loader and install the server; off by default - without it JarProbe downloads nothing
     * @param minecraftEulaAccepted the user accepted the Minecraft EULA themselves (the checkbox of the dialog,
     *                        --accept-minecraft-eula in the CLI). Without it nothing is downloaded and no eula.txt
     *                        is created: JarProbe never accepts the licence on their behalf
     */
    public record Options(Duration timeout, boolean staticOnly, Path workRoot, boolean viaServer,
                          Path serverTemplate, Path serverTemplates,
                          boolean installServer, boolean minecraftEulaAccepted, boolean sandbox,
                          Path clientTemplate) {
        public Options {
            if (clientTemplate != null && (viaServer || staticOnly))
                throw new IllegalArgumentException("The client requires a run of its own");
        }

        public Options(Duration timeout, boolean staticOnly, Path workRoot, boolean viaServer,
                       Path serverTemplate, Path serverTemplates, boolean installServer, boolean minecraftEulaAccepted,
                       boolean sandbox) {
            this(timeout, staticOnly, workRoot, viaServer, serverTemplate, serverTemplates, installServer,
                    minecraftEulaAccepted, sandbox, null);
        }

        /** The mod runs in a prepared client: in the sandbox or on this machine, as these options say. */
        public Options withClient(Path template) {
            return new Options(timeout, false, workRoot, false, null, null, false, false,
                    sandbox, java.util.Objects.requireNonNull(template));
        }

        public Options withSandbox(boolean enabled) {
            return new Options(timeout, staticOnly, workRoot, viaServer, serverTemplate, serverTemplates,
                    installServer, minecraftEulaAccepted, enabled, clientTemplate);
        }

        public Options(Duration timeout, boolean staticOnly, Path workRoot, boolean viaServer,
                       Path serverTemplate, Path serverTemplates, boolean installServer, boolean minecraftEulaAccepted) {
            this(timeout,staticOnly,workRoot,viaServer,serverTemplate,serverTemplates,installServer,minecraftEulaAccepted,false);
        }

        /** The server run from a prepared library, without the automatic install. */
        public Options(Duration timeout, boolean staticOnly, Path workRoot,
                       boolean viaServer, Path serverTemplate, Path serverTemplates) {
            this(timeout, staticOnly, workRoot, viaServer, serverTemplate, serverTemplates, false, false);
        }

        /** The server run with an explicit template or the default library. */
        public Options(Duration timeout, boolean staticOnly, Path workRoot,
                       boolean viaServer, Path serverTemplate) {
            this(timeout, staticOnly, workRoot, viaServer, serverTemplate, null);
        }

        Options withTimeout(Duration limit) {
            return new Options(limit, staticOnly, workRoot, viaServer, serverTemplate, serverTemplates,
                    installServer, minecraftEulaAccepted, sandbox, clientTemplate);
        }

        /** The same options with the automatic install allowed: the dialog of the window asked the user. */
        public Options withInstall(boolean eulaAccepted) {
            return new Options(timeout, staticOnly, workRoot, true, serverTemplate, serverTemplates,
                    true, eulaAccepted, sandbox);
        }

        /** The same server run with the server already chosen. */
        Options withTemplate(Path template) {
            return new Options(timeout, staticOnly, workRoot, true, template, serverTemplates,
                    installServer, minecraftEulaAccepted, sandbox);
        }

        /** The ordinary run with java -jar: the default mode. */
        public Options(Duration timeout, boolean staticOnly, Path workRoot) {
            this(timeout, staticOnly, workRoot, false, null);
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

    /** Avoid prompting for a server for a sample that will never be run. Rechecked at scan time. */
    public static boolean blockedBySignature(Path jar) throws IOException {
        return Signatures.lookup(digest(jar, "SHA-256")) != null;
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
        return run(target, options, progress, detail, installer, null);
    }

    public static ScanReport runWithPlan(Path target, Options options, InstallPlan approved,
                                         Consumer<Phase> progress, Consumer<String> detail)
            throws IOException, InterruptedException {
        return run(target, options, progress, detail, ServerInstaller.official(), approved);
    }

    private static ScanReport run(Path target, Options options, Consumer<Phase> progress, Consumer<String> detail,
                                  ServerInstaller installer, InstallPlan approved) throws IOException, InterruptedException {
        progress.accept(Phase.STATIC_ANALYSIS);
        ScanReport.Target info = new ScanReport.Target(target.toAbsolutePath().toString(), Files.size(target), digest(target,"SHA-256"));
        Signatures.Match signature = Signatures.lookup(info.sha256());
        JarScanner scanner = JarScanner.withDefaultRules();
        List<Finding> staticFindings = new ArrayList<>(scanner.scan(target));

        DynamicRunner.Result result = null;
        ScanReport.ServerMode server = null;
        ScanReport.UnverifiedMod skippedMod = null;
        if (signature == null && !options.staticOnly() && options.sandbox() && !options.viaServer() && options.clientTemplate() == null
                && ModLoaderDetector.detect(target).isPresent()) {
            options = new Options(options.timeout(),
                    false, options.workRoot(), true, options.serverTemplate(), options.serverTemplates(),
                    false, false, true);
        }
        if (signature != null) {
            staticFindings.addFirst(signature.finding(info.sha256()));
            result = DynamicRunner.Result.skipped(Lang.t("Execution blocked by a SHA-256 signature",
                    "Запуск заблокирован по сигнатуре SHA-256"));
        } else if (options.staticOnly()) {
            result = DynamicRunner.Result.skipped(Lang.t("the run is off with --static-only", "запуск отключён флагом --static-only"));
        } else if (options.viaServer() && ServerMod.clientOnly(target)) {
            String reason = Lang.t("Fabric declares environment=client. A dedicated server cannot load this mod.",
                    "В fabric.mod.json указано environment=client. Выделенный сервер не загрузит этот мод.");
            result = DynamicRunner.Result.skipped(reason);
            skippedMod = new ScanReport.UnverifiedMod("Fabric", reason,
                    Lang.t("Only static analysis was performed. Client code requires a Minecraft client.",
                            "Выполнена только статическая проверка. Для клиентского кода нужен клиент Minecraft."),
                    Lang.t("Client-only mod", "Клиентский мод"));
        } else if (options.sandbox()) {
            try {
                if (approved != null && options.installServer() && options.minecraftEulaAccepted()) {
                    progress.accept(Phase.SERVER_INSTALL);
                    new SandboxFabric().install(approved, true, detail);
                    options = new Options(options.timeout(), false, options.workRoot(), true,
                            approved.target(), options.serverTemplates(), false, false, true);
                }
                progress.accept(Phase.DYNAMIC_RUN);
                if (options.viaServer()) {
                    options = options.withTemplate(LinuxSandbox.serverTemplate(target, options));
                }
                var isolated = LinuxSandbox.run(target, info.sha256(), options, detail);
                result = new DynamicRunner.Result(isolated.run(), isolated.events(), null);
                server = isolated.run().server();
                skippedMod = isolated.unverified();
                staticFindings.addAll(isolated.dumps());
            } catch (IOException e) {
                String reason = Lang.t("Sandbox failed. No local retry. ", "Сбой песочницы. Локального запуска не было. ")
                        + e.getMessage();
                result = DynamicRunner.Result.skipped(reason);
                skippedMod = new ScanReport.UnverifiedMod("JAR", reason,
                        Lang.t("Only static findings are available.", "Доступны только результаты статического анализа."),
                        Lang.t("Sandbox unavailable", "Песочница недоступна"));
            }
        } else if (options.clientTemplate() != null) {
            progress.accept(Phase.DYNAMIC_RUN);
            try {
                result = ClientRunner.runLocal(target, options.clientTemplate(), options.workRoot(), options.timeout(), detail);
                skippedMod = ClientRunner.problem(result.run());
            } catch (IOException e) {
                String reason = Lang.t("The client did not start. ", "Клиент не запустился. ") + e.getMessage();
                result = DynamicRunner.Result.skipped(reason);
                skippedMod = new ScanReport.UnverifiedMod("Fabric", reason,
                        Lang.t("Only static findings are available.", "Доступны только результаты статического анализа."),
                        Lang.t("Client unavailable", "Клиент недоступен"));
            }
        } else {
            if (options.viaServer()) {
                try {
                    // The server runner reports its own steps: the install (17c) comes before the run.
                    ServerRunner.Outcome outcome = new ServerRunner(options.workRoot(), installer)
                            .run(target, options, progress, detail);
                    result = outcome.result();
                    server = outcome.mode();
                } catch (ServerRunner.BlockedDependency e) {
                    result = DynamicRunner.Result.skipped(e.getMessage());
                    skippedMod = new ScanReport.UnverifiedMod("JAR", e.getMessage(),
                            Lang.t("Check the template dependencies.", "Проверьте зависимости в шаблоне."),
                            Lang.t("Server run blocked", "Запуск сервера заблокирован"));
                } catch (ServerRunner.Unavailable e) {
                    // Any failure falls back to the ordinary run, and the report says so: a mod that never ran is not clean.
                    server = ScanReport.ServerMode.fallback(
                            options.serverTemplate() == null ? null : options.serverTemplate().toString(),
                            e.getMessage(), e.officialSite());
                }
            }
            if (result == null) {
                progress.accept(Phase.DYNAMIC_RUN);
                result = new DynamicRunner(options.workRoot()).run(target, options.timeout());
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

        ScanReport.Run run = server == null ? result.run() : result.run().withServer(server);
        // On a loader's server most of the events are the server's own start: only those with the mod on the stack count.
        boolean withLoader = run.ranOnServer() || run.client() != null;
        Set<String> modClasses = withLoader ? ServerNoise.classesOf(target) : null;
        Set<String> gameClasses = withLoader ? TemplateClasses.of(template(options, server)) : null;
        if (options.sandbox() && !options.staticOnly()) run = run.inSandbox();
        if (run.executed() && !options.sandbox()) {
            run = run.observed(RunEvidence.collect(target, run, result.findings(), modClasses),
                    RunEvidence.vmHidden(result.findings(), modClasses));
            if (run.client() != null && !run.observation().agentReady()) {
                skippedMod = ScanReport.UnverifiedMod.notObserved();
            }
        }
        return ReportBuilder.build(info, staticFindings, run, dynamicFindings,
                signature != null || run.client() != null || skippedMod != null ? skippedMod : unverifiedMod(target, options, server, staticFindings, run.workDir()), Libraries.DEFAULT, modClasses, gameClasses);
    }

    /** What the client or the server of the run was copied from. In the sandbox the server names its copy in there. */
    private static Path template(Options options, ScanReport.ServerMode server) {
        if (options.clientTemplate() != null) {
            return options.clientTemplate();
        }
        return options.sandbox() ? options.serverTemplate() : Path.of(server.template());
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
    static ScanReport.UnverifiedMod unverifiedMod(Path target, Options options, ScanReport.ServerMode server,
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

    static String digest(Path file, String algorithm) throws IOException {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance(algorithm);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Missing digest algorithm", e);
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
