package io.github.elarnn.jarprobe.cli;

import io.github.elarnn.jarprobe.cli.ScanReport.MethodCorrelation;
import io.github.elarnn.jarprobe.cli.fixtures.Sleeper;
import io.github.elarnn.jarprobe.core.Category;
import io.github.elarnn.jarprobe.core.RiskLevel;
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

        assertEquals(Verdict.SUSPICIOUS, report.verdict());
        MethodCorrelation main = only(report, "net.NetSample", "main");
        assertEquals(RiskLevel.HIGH, main.risk());
        assertEquals(Category.NETWORK, main.dynamicFindings().get(0).category());
    }

    @Test
    void fileSample() throws Exception {
        ScanReport report = scan("file-sample");

        assertEquals(Verdict.REVIEW, report.verdict());
        MethodCorrelation main = only(report, "file.FileSample", "main");
        assertEquals(5, main.staticFindings().size());
        assertEquals(5, main.dynamicFindings().size());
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
        assertTrue(report.reasons().get(0).contains(ScanReport.UnverifiedMod.TITLE), report.reasons().toString());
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

    /** A jar with the Sleeper class; mainClass == null - no Main-Class in the manifest. */
    private Path jar(String fileName, String mainClass) throws IOException {
        Manifest manifest = new Manifest();
        manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        if (mainClass != null) {
            manifest.getMainAttributes().put(Attributes.Name.MAIN_CLASS, mainClass);
        }
        Path jar = workRoot.resolve(fileName);
        String classFile = Sleeper.class.getName().replace('.', '/') + ".class";
        try (OutputStream file = Files.newOutputStream(jar);
             JarOutputStream out = new JarOutputStream(file, manifest);
             InputStream classBytes = Sleeper.class.getClassLoader().getResourceAsStream(classFile)) {
            out.putNextEntry(new JarEntry(classFile));
            classBytes.transferTo(out);
            out.closeEntry();
        }
        return jar;
    }
}
