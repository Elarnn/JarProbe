/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli;

import io.github.elarnn.jarprobe.cli.ScanReport.MethodCorrelation;
import io.github.elarnn.jarprobe.cli.fixtures.Sleeper;
import io.github.elarnn.jarprobe.cli.fixtures.SleepingRelauncher;
import io.github.elarnn.jarprobe.core.Category;
import io.github.elarnn.jarprobe.core.Finding;
import io.github.elarnn.jarprobe.core.RiskLevel;
import io.github.elarnn.jarprobe.core.Source;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/** Full scan of the samples: static analysis, run under the agent, correlation and verdict. */
class ScanTest {

    private static final Path SAMPLES_DIR = Path.of(System.getProperty("jarprobe.samplesDir"));
    private static final String SAMPLES = "io.github.elarnn.jarprobe.samples.";

    @TempDir
    Path workRoot;

    @Test
    void netSample() throws Exception {
        ScanReport report = scan("net-sample");

        assertEquals(Verdict.REVIEW, report.verdict());
        MethodCorrelation main = only(report, "net.NetSample", "main");
        assertEquals(RiskLevel.MEDIUM, main.risk());
        assertEquals(Category.NETWORK, main.dynamicFindings().get(0).category());
    }

    @Test
    void fileSample() throws Exception {
        ScanReport report = scan("file-sample");

        assertEquals(Verdict.REVIEW, report.verdict());
        MethodCorrelation main = only(report, "file.FileSample", "main");
        assertEquals(5, main.staticFindings().size());
        assertEquals(5, main.dynamicFindings().size());
        assertEquals(Assessment.Coverage.OBSERVED, report.assessment().coverage());
        assertTrue(report.run().observation().agentReady());
        assertTrue(report.run().observation().mainOnStack());
        assertEquals(5, report.run().observation().targetEvents());
    }

    @Test
    void execSample() throws Exception {
        ScanReport report = scan("exec-sample");

        assertEquals(Verdict.DANGEROUS, report.verdict());
        MethodCorrelation main = only(report, "exec.ExecSample", "main");
        assertEquals(RiskLevel.CRITICAL, main.risk());
        assertEquals(2, main.dynamicFindings().size());
    }

    @Test
    void loaderSample() throws Exception {
        ScanReport report = scan("loader-sample");

        assertEquals(Verdict.DANGEROUS, report.verdict());
        assertEquals(RiskLevel.CRITICAL, correlation(report, "loader.LoaderSample$BytesClassLoader", "define").risk());
        assertEquals(RiskLevel.CRITICAL, correlation(report, "loader.LoaderSample", "main").risk());
        assertEquals(RiskLevel.MEDIUM, correlation(report, "loader.LoaderSample", "runPayload").risk());
        assertTrue(report.dynamicOnly().isEmpty(), report.dynamicOnly().toString());
        assertEquals(0, report.run().exitCode());
    }

    @Test
    void modSampleIsJudgedByStaticAnalysis() throws Exception {
        ScanReport report = scan("mod-sample");

        assertEquals(Verdict.SUSPICIOUS, report.verdict());
        assertTrue(report.run().executed());
        assertTrue(report.confirmed().isEmpty());
        assertEquals(2, report.metadata().size());
        assertTrue(report.staticOnly().stream().anyMatch(f -> f.category() == Category.NETWORK && f.risk() == RiskLevel.HIGH));
    }

    @Test
    void staticOnlyDoesNotRunAndKeepsUnconfirmedRisk() throws Exception {
        ScanReport report = Scan.run(sample("loader-sample"), new Scan.Options(Duration.ofSeconds(30), true, workRoot));

        assertFalse(report.run().executed());
        assertTrue(report.run().skippedReason().contains("--static-only"));
        assertTrue(report.confirmed().isEmpty());
        // Without confirmation by the run the maximum is HIGH, not CRITICAL.
        assertEquals(Verdict.SUSPICIOUS, report.verdict());
    }

    @Test
    void hangingProgramIsStoppedByTimeout() throws Exception {
        Path jar = jar("sleeper.jar", Sleeper.class.getName());

        ScanReport report = Scan.run(jar, new Scan.Options(Duration.ofSeconds(2), false, workRoot));

        assertTrue(report.run().executed());
        assertTrue(report.run().timedOut());
        assertNull(report.run().exitCode());
        assertTrue(report.run().durationMillis() < 15_000, "раннер ждал дольше таймаута: " + report.run().durationMillis());
    }

    @Test
    void reportsPhasesInOrder() throws Exception {
        List<Scan.Phase> phases = new ArrayList<>();
        Scan.run(sample("loader-sample"), new Scan.Options(Duration.ofSeconds(60), false, workRoot), phases::add);
        assertEquals(List.of(Scan.Phase.STATIC_ANALYSIS, Scan.Phase.DYNAMIC_RUN, Scan.Phase.DUMPS_ANALYSIS,
                Scan.Phase.REPORT), phases);

        phases.clear();
        Scan.run(sample("loader-sample"), new Scan.Options(Duration.ofSeconds(60), true, workRoot), phases::add);
        assertEquals(List.of(Scan.Phase.STATIC_ANALYSIS, Scan.Phase.REPORT), phases);
    }

    @Test
    void interruptStopsLaunchedProgram() throws Exception {
        Path jar = jar("sleeper.jar", Sleeper.class.getName());
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread scan = new Thread(() -> {
            try {
                Scan.run(jar, new Scan.Options(Duration.ofSeconds(120), false, workRoot));
                failure.set(new AssertionError("сканирование завершилось без прерывания"));
            } catch (InterruptedException expected) {
                // as expected
            } catch (Throwable e) {
                failure.set(e);
            }
        });
        // Descendants that existed before the scan (on Windows - the JVM's own conhost.exe) are not part of the check.
        Set<Long> before = ProcessHandle.current().descendants().map(ProcessHandle::pid).collect(Collectors.toSet());
        scan.start();
        // Wait until the scanner launches the program - we interrupt exactly the wait for its completion.
        long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        List<ProcessHandle> launched = List.of();
        while (launched.isEmpty()) {
            if (System.nanoTime() > deadline) {
                fail("сканер не запустил программу");
            }
            Thread.sleep(50);
            launched = ProcessHandle.current().descendants().filter(p -> !before.contains(p.pid())).toList();
        }

        scan.interrupt();
        scan.join(15_000);

        assertFalse(scan.isAlive(), "сканирование не остановилось после прерывания");
        assertNull(failure.get(), () -> String.valueOf(failure.get()));
        assertTrue(launched.stream().noneMatch(ProcessHandle::isAlive), "запущенная программа осталась жить");
    }

    @Test
    void relaunchSampleChildJvmsAreObservedAndSigned() throws Exception {
        ScanReport report = scan("relaunch-sample");

        assertEquals(Verdict.DANGEROUS, report.verdict(), report.reasons().toString());
        assertEquals(0, report.run().exitCode());
        List<Finding> events = ReportSections.timeline(report);
        List<Finding> relaunches = events.stream()
                .filter(f -> "SELF_RELAUNCH".equals(ReportSections.evidence(f, "event="))).toList();
        assertEquals(2, relaunches.size(), events.toString());
        assertEquals(2, report.run().observation().childProcesses());
        assertTrue(relaunches.stream().allMatch(f -> f.risk() == RiskLevel.HIGH && f.category() == Category.PROCESS));

        Map<String, String> labels = ReportSections.processLabels(report);
        assertEquals(3, labels.size(), labels.toString());
        assertEquals(1, labels.values().stream().filter(l -> l.startsWith("основной процесс")).count());
        assertTrue(labels.values().contains("дочерний процесс 1 (pid " + pidOfChild(labels, 1) + ")"));
        assertTrue(labels.values().stream().anyMatch(l -> l.startsWith("дочерний процесс 2")), labels.toString());
        // The fake file and localhost in the second stages also made it into the report, labelled with child processes.
        assertTrue(events.stream().anyMatch(f -> f.category() == Category.NETWORK
                && "child".equals(ReportSections.evidence(f, "role="))), events.toString());
        assertTrue(events.stream().anyMatch(f -> f.category() == Category.FILE
                && f.description().contains("jarprobe-relaunch-")), events.toString());
        assertTrue(ReportSections.timelineByProcess(report).size() >= 3);
        assertTrue(TextReport.render(report).contains("[дочерний процесс 1"));
        assertTrue(HtmlReport.render(report).contains("дочерний процесс 2"));
    }

    @Test
    void timeoutAndInterruptReachChildJvms() throws Exception {
        Path jar = jar("relauncher.jar", SleepingRelauncher.class.getName(), SleepingRelauncher.class);
        Set<Long> before = ProcessHandle.current().descendants().map(ProcessHandle::pid).collect(Collectors.toSet());

        ScanReport report = Scan.run(jar, new Scan.Options(Duration.ofSeconds(5), false, workRoot));

        assertTrue(report.run().timedOut());
        assertNull(report.run().exitCode());
        // The second JVM hung and must be killed together with the first.
        List<Finding> events = ReportSections.timeline(report);
        assertTrue(events.stream().anyMatch(f -> "SELF_RELAUNCH".equals(ReportSections.evidence(f, "event="))), events.toString());
        Set<String> pids = events.stream().map(f -> ReportSections.evidence(f, "pid=")).filter(p -> p != null)
                .collect(Collectors.toSet());
        for (String pid : pids) {
            Optional<ProcessHandle> handle = ProcessHandle.of(Long.parseLong(pid));
            assertTrue(handle.isEmpty() || !handle.get().isAlive(), "процесс " + pid + " остался жить");
        }
        assertTrue(ProcessHandle.current().descendants()
                .filter(p -> !before.contains(p.pid()))
                .noneMatch(p -> p.info().command().map(c -> c.toLowerCase().contains("java")).orElse(false)),
                "после сканирования остались JVM");
    }

    @Test
    void jarWithoutMainClassIsNotRun() throws Exception {
        Path jar = jar("library.jar", null);

        ScanReport report = Scan.run(jar, new Scan.Options(Duration.ofSeconds(30), false, workRoot));

        assertFalse(report.run().executed());
        assertTrue(report.run().skippedReason().contains("Main-Class"), report.run().skippedReason());
    }

    @Test
    void modWithoutMainClassIsNeverClean() throws Exception {
        Path mod = modJar("fabric-mod.jar", "fabric.mod.json", "{\"schemaVersion\":1,\"id\":\"quiet\",\"version\":\"1\"}");

        ScanReport report = Scan.run(mod, new Scan.Options(Duration.ofSeconds(30), false, workRoot));

        assertFalse(report.run().executed());
        assertNotNull(report.unverified());
        assertEquals("Fabric", report.unverified().modKind());
        assertEquals(Verdict.REVIEW, report.verdict());
        assertTrue(report.reasons().get(0).contains(ScanReport.UnverifiedMod.modTitle()), report.reasons().toString());
    }

    @Test
    void pluginWithoutMainClassIsMarkedUnverified() throws Exception {
        Path plugin = modJar("plugin.jar", "plugin.yml", "name: Quiet\nmain: a.Quiet\n");

        ScanReport report = Scan.run(plugin, new Scan.Options(Duration.ofSeconds(30), false, workRoot));

        assertNotNull(report.unverified());
        assertTrue(report.unverified().modKind().contains("plugin.yml"), report.unverified().modKind());
    }

    @Test
    void ordinaryProgramsAndStaticOnlyRunsAreNotMarkedUnverified() throws Exception {
        Path library = jar("library.jar", null);
        Path mod = modJar("fabric-mod.jar", "fabric.mod.json", "{\"schemaVersion\":1,\"id\":\"quiet\",\"version\":\"1\"}");

        // An ordinary library without mod metadata is not a mod, no mark.
        assertNull(Scan.run(library, new Scan.Options(Duration.ofSeconds(30), false, workRoot)).unverified());
        // The run was disabled by the user - this is not the case where the run "verified nothing".
        assertNull(Scan.run(mod, new Scan.Options(Duration.ofSeconds(30), true, workRoot)).unverified());
        // An application with Main-Class is run as usual.
        assertNull(scan("loader-sample").unverified());
    }

    @Test
    void jsonReportCarriesUnverifiedBlock() throws Exception {
        Path mod = modJar("fabric-mod.jar", "fabric.mod.json", "{\"schemaVersion\":1,\"id\":\"quiet\",\"version\":\"1\"}");

        Path file = workRoot.resolve("report.json");
        JsonReport.write(Scan.run(mod, new Scan.Options(Duration.ofSeconds(30), false, workRoot)), file);
        String json = Files.readString(file);

        assertTrue(json.contains("\"unverified\""), json);
        assertTrue(json.contains("\"modKind\" : \"Fabric\""), json);
    }

    @Test
    void vmCheckSampleIsFlaggedByStaticRuleAndConfirmedByTheRun() throws Exception {
        ScanReport report = scan("vm-check-sample");

        assertFalse(report.run().vmHidden(), "подменять было нечего");
        MethodCorrelation main = correlation(report, "vmcheck.VmCheckSample", "main");
        assertTrue(main.staticFindings().stream().anyMatch(f -> f.category() == Category.ANALYSIS_EVASION),
                main.staticFindings().toString());
        assertTrue(main.dynamicFindings().stream().anyMatch(f -> f.category() == Category.ANALYSIS_EVASION),
                main.dynamicFindings().toString());
        assertTrue(main.risk().compareTo(RiskLevel.HIGH) >= 0, main.risk().toString());
        assertFalse(TextReport.render(report).contains(ScanReport.Run.vmHiddenTitle()));
    }

    @Test
    void replacedVmMarkerIsMarkedInEveryReport() throws Exception {
        ScanReport report = Scan.run(jar("wsl.jar", WslReader.class.getName(), WslReader.class),
                new Scan.Options(Duration.ofSeconds(60), false, workRoot));

        assertTrue(report.run().vmHidden());
        List<Finding> events = ReportSections.timeline(report);
        assertTrue(events.stream().anyMatch(f -> "5.15.153.1-generic".equals(ReportSections.evidence(f, "returned="))),
                events.toString());

        assertTrue(TextReport.render(report).contains(ScanReport.Run.vmHiddenTitle()));
        assertTrue(HtmlReport.render(report).contains("vm-hidden"));
        Path file = workRoot.resolve("hidden.json");
        JsonReport.write(report, file);
        assertTrue(Files.readString(file).contains("\"vmHidden\" : true"));
    }

    @Test
    void onAServerOnlyTheReadsOfTheModCount() {
        Finding read = new Finding(Source.DYNAMIC, Category.ANALYSIS_EVASION, RiskLevel.LOW, "net.minecraft.Util", "os",
                "read", List.of("returned=5.15.153.1-generic", "at net.minecraft.Util.os(Util.java:1)",
                        "at com.example.Mod.onInitialize(Mod.java:5)"));

        assertTrue(RunEvidence.vmHidden(List.of(read), null));
        assertTrue(RunEvidence.vmHidden(List.of(read), Set.of("com.example.Mod")));
        assertFalse(RunEvidence.vmHidden(List.of(read), Set.of("com.example.Other")));
        assertFalse(RunEvidence.vmHidden(List.of(), null));
    }

    /** Pretends to run on the kernel of WSL and reads its version, like a check for a virtual machine. */
    public static final class WslReader {
        public static void main(String[] args) {
            System.setProperty("os.version", "5.15.153.1-microsoft-standard-WSL2");
            System.out.println(System.getProperty("os.version"));
        }
    }

    private ScanReport scan(String sample) throws IOException, InterruptedException {
        return Scan.run(sample(sample), new Scan.Options(Duration.ofSeconds(60), false, workRoot));
    }

    private static Path sample(String name) {
        return SAMPLES_DIR.resolve(name + ".jar");
    }

    private static MethodCorrelation only(ScanReport report, String sampleClass, String method) {
        assertEquals(1, report.confirmed().size(), report.confirmed().toString());
        return correlation(report, sampleClass, method);
    }

    private static MethodCorrelation correlation(ScanReport report, String sampleClass, String method) {
        return report.confirmed().stream()
                .filter(c -> c.className().equals(SAMPLES + sampleClass) && c.methodName().equals(method))
                .findFirst()
                .orElseThrow(() -> new AssertionError("нет связки для " + sampleClass + "." + method + ": " + report.confirmed()));
    }

    /** A jar without Main-Class with a single mod or plugin metadata file. */
    private Path modJar(String fileName, String entryName, String content) throws IOException {
        Manifest manifest = new Manifest();
        manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        Path jar = workRoot.resolve(fileName);
        try (OutputStream file = Files.newOutputStream(jar);
             JarOutputStream out = new JarOutputStream(file, manifest)) {
            out.putNextEntry(new JarEntry(entryName));
            out.write(content.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            out.closeEntry();
        }
        return jar;
    }

    private static String pidOfChild(Map<String, String> labels, int number) {
        return labels.entrySet().stream()
                .filter(e -> e.getValue().startsWith("дочерний процесс " + number + " "))
                .map(Map.Entry::getKey)
                .findFirst()
                .orElseThrow();
    }

    /** A jar with the Sleeper class; mainClass == null - no Main-Class in the manifest. */
    private Path jar(String fileName, String mainClass) throws IOException {
        return jar(fileName, mainClass, Sleeper.class);
    }

    private Path jar(String fileName, String mainClass, Class<?> content) throws IOException {
        Manifest manifest = new Manifest();
        manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        if (mainClass != null) {
            manifest.getMainAttributes().put(Attributes.Name.MAIN_CLASS, mainClass);
        }
        Path jar = workRoot.resolve(fileName);
        String classFile = content.getName().replace('.', '/') + ".class";
        try (OutputStream file = Files.newOutputStream(jar);
             JarOutputStream out = new JarOutputStream(file, manifest);
             InputStream classBytes = content.getClassLoader().getResourceAsStream(classFile)) {
            out.putNextEntry(new JarEntry(classFile));
            classBytes.transferTo(out);
            out.closeEntry();
        }
        return jar;
    }
}
