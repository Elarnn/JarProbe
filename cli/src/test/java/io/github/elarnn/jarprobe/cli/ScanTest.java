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
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
    void jarWithoutMainClassIsNotRun() throws Exception {
        Path jar = jar("library.jar", null);

        ScanReport report = Scan.run(jar, new Scan.Options(Duration.ofSeconds(30), false, workRoot));

        assertFalse(report.run().executed());
        assertTrue(report.run().skippedReason().contains("Main-Class"), report.run().skippedReason());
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
