/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.agent;

import io.github.elarnn.jarprobe.core.Category;
import io.github.elarnn.jarprobe.core.Finding;
import io.github.elarnn.jarprobe.core.FindingJson;
import io.github.elarnn.jarprobe.core.RiskLevel;
import io.github.elarnn.jarprobe.core.Source;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * End-to-end check: a sample from test-samples is run in a separate JVM under the built agent.jar
 * with the output=... argument, and the resulting file is read as core findings.
 */
class AgentOutputTest {

    private static final Path AGENT_JAR = Path.of(System.getProperty("jarprobe.agentJar"));
    private static final Path SAMPLES_DIR = Path.of(System.getProperty("jarprobe.samplesDir"));
    private static final String SAMPLES_PACKAGE = "io.github.elarnn.jarprobe.samples.";

    @TempDir
    Path workDir;

    @Test
    void netSampleConnectionIsReported() throws Exception {
        List<Finding> findings = runSample("net-sample");

        Finding connect = single(findings, Category.NETWORK);
        assertEquals(Source.DYNAMIC, connect.source());
        assertEquals(RiskLevel.MEDIUM, connect.risk());
        assertOrigin(connect, "net.NetSample", "main");
        assertTrue(connect.evidence().containsAll(List.of("host=localhost", "port=8080")), connect.evidence().toString());
    }

    @Test
    void fileSampleReportsEveryFileApi() throws Exception {
        List<Finding> files = ofCategory(runSample("file-sample"), Category.FILE);

        assertEquals(Set.of(
                "via=java.nio.file.Files.newOutputStream",
                "via=java.io.FileInputStream.open",
                "via=java.io.RandomAccessFile.open",
                "via=java.io.FileOutputStream.open",
                "via=java.nio.file.Files.newByteChannel"), evidenceWithPrefix(files, "via="));
        for (Finding file : files) {
            assertOrigin(file, "file.FileSample", "main");
        }
        // Without lang= the descriptions are in English.
        assertTrue(files.stream().anyMatch(f -> f.description().startsWith("Reading the file")
                && f.description().endsWith("accounts.json")), files.toString());
    }

    @Test
    void execSampleReportsBothProcessApis() throws Exception {
        List<Finding> processes = ofCategory(runSample("exec-sample"), Category.PROCESS);

        assertEquals(2, processes.size());
        for (Finding process : processes) {
            assertEquals(RiskLevel.HIGH, process.risk());
            assertOrigin(process, "exec.ExecSample", "main");
            assertTrue(process.evidence().contains("command=[java, -version]"), process.evidence().toString());
        }
    }

    @Test
    void loaderSampleReportsDynamicClassesWithDumps() throws Exception {
        List<Finding> findings = runSample("loader-sample");

        List<Finding> defines = ofCategory(findings, Category.CLASS_LOADING);
        assertEquals(3, defines.size());
        for (Finding define : defines) {
            assertEquals(RiskLevel.HIGH, define.risk());
            Path dump = Path.of(evidenceValue(define, "dump="));
            assertTrue(Files.isRegularFile(dump), "дамп не найден: " + dump);
        }
        assertOrigin(defines.get(0), "loader.LoaderSample$BytesClassLoader", "define");

        List<Finding> reflection = ofCategory(findings, Category.REFLECTION);
        assertEquals(4, reflection.size(), reflection.toString());
        assertTrue(evidenceWithPrefix(reflection, "name=").contains(
                "name=" + SAMPLES_PACKAGE + "loader.DynamicPayload"));
    }

    @Test
    void relaunchSampleSecondStagesRunUnderAgentAndAreSignedByProcess() throws Exception {
        // The agent is attached only to the main JVM and JAVA_TOOL_OPTIONS is not set in the environment: the hook returns it to child JVMs.
        List<Finding> findings = runSample("relaunch-sample");

        List<Finding> relaunches = findings.stream()
                .filter(f -> evidenceValue(f, "event=").equals("SELF_RELAUNCH")).toList();
        assertEquals(2, relaunches.size(), findings.toString());
        for (Finding relaunch : relaunches) {
            assertEquals(Category.PROCESS, relaunch.category());
            assertEquals(RiskLevel.HIGH, relaunch.risk());
            assertEquals("main", evidenceValue(relaunch, "role="));
        }

        String mainPid = evidenceValue(relaunches.get(0), "pid=");
        Set<String> childPids = findings.stream()
                .filter(f -> evidenceValue(f, "role=").equals("child"))
                .map(f -> evidenceValue(f, "pid="))
                .collect(Collectors.toSet());
        assertEquals(2, childPids.size(), "события должны прийти от двух дочерних JVM: " + findings);
        assertFalse(childPids.contains(mainPid));
        for (Finding f : findings) {
            if (evidenceValue(f, "role=").equals("child")) {
                assertEquals(mainPid, evidenceValue(f, "ppid="), f.toString());
            }
        }
        // Second stage: a fake file in a temp folder and a connection to localhost.
        List<Finding> childFindings = findings.stream().filter(f -> evidenceValue(f, "role=").equals("child")).toList();
        assertTrue(childFindings.stream().anyMatch(f -> f.category() == Category.FILE
                && f.description().contains("jarprobe-relaunch-")), childFindings.toString());
        assertTrue(childFindings.stream().anyMatch(f -> f.category() == Category.NETWORK), childFindings.toString());
    }

    @Test
    void vmCheckSampleExitsOnABlacklistedEnvironmentAndIsReported() throws Exception {
        // The virtual machine is simulated through configuration: os.name is set to a value with a blacklist word.
        List<Finding> findings = runSample("vm-check-sample", "", "-Dos.name=Linux QEMU");

        assertTrue(ofCategory(findings, Category.FILE).stream().noneMatch(f -> f.description().contains("jarprobe-vmcheck-")),
                "образец должен был завершиться до записи файла: " + findings);
        List<Finding> reads = ofCategory(findings, Category.ANALYSIS_EVASION);
        assertEquals(3, reads.size(), reads.toString());
        for (Finding read : reads) {
            assertEquals(RiskLevel.LOW, read.risk());
            assertEquals("ENV_PROPERTY_READ", evidenceValue(read, "event="));
            assertOrigin(read, "vmcheck.VmCheckSample", "main");
            assertTrue(read.evidence().stream().noneMatch(e -> e.startsWith("returned=")), read.evidence().toString());
        }
        assertEquals(Set.of("property=os.name", "property=java.vm.name", "property=java.vm.vendor"),
                evidenceWithPrefix(reads, "property="));
        assertTrue(evidenceWithPrefix(reads, "value=").contains("value=Linux QEMU"));
    }

    @Test
    void hideVmLetsTheSampleRunToTheHarmlessAction() throws Exception {
        List<Finding> findings = runSample("vm-check-sample", ",hideVm=1,lang=ru", "-Dos.name=Linux QEMU");

        assertTrue(ofCategory(findings, Category.FILE).stream().anyMatch(f -> f.description().contains("jarprobe-vmcheck-")),
                "с включённой опцией образец должен записать фейковый файл: " + findings);
        List<Finding> reads = ofCategory(findings, Category.ANALYSIS_EVASION);
        assertEquals(3, reads.size(), reads.toString());
        assertTrue(evidenceWithPrefix(reads, "returned=").contains("returned=Linux"), reads.toString());
        assertTrue(evidenceWithPrefix(reads, "returned=").contains("returned=Oracle Corporation"), reads.toString());
        assertTrue(reads.stream().anyMatch(f -> f.description().contains("подменённое значение")), reads.toString());
    }

    private List<Finding> runSample(String sample) throws IOException, InterruptedException {
        return runSample(sample, "");
    }

    private List<Finding> runSample(String sample, String extraAgentArgs, String... jvmArgs)
            throws IOException, InterruptedException {
        Path events = workDir.resolve("events.jsonl");
        Path log = workDir.resolve("output.log");
        String java = ProcessHandle.current().info().command().orElseThrow();
        List<String> command = new ArrayList<>(List.of(java, "-javaagent:" + AGENT_JAR + "=output=" + events + extraAgentArgs));
        command.addAll(List.of(jvmArgs));
        command.addAll(List.of("-jar", SAMPLES_DIR.resolve(sample + ".jar").toString()));
        Process process = new ProcessBuilder(command)
                .directory(workDir.toFile())
                .redirectErrorStream(true)
                .redirectOutput(log.toFile())
                .start();
        if (!process.waitFor(60, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            fail(sample + " не завершился за 60 секунд:\n" + Files.readString(log));
        }
        if (process.exitValue() != 0) {
            fail(sample + " завершился с кодом " + process.exitValue() + ":\n" + Files.readString(log));
        }
        return FindingJson.readLines(events);
    }

    private static void assertOrigin(Finding finding, String sampleClass, String method) {
        assertEquals(SAMPLES_PACKAGE + sampleClass, finding.className(), finding.toString());
        assertEquals(method, finding.methodName(), finding.toString());
    }

    private static Finding single(List<Finding> findings, Category category) {
        List<Finding> matching = ofCategory(findings, category);
        assertEquals(1, matching.size(), matching.toString());
        return matching.get(0);
    }

    private static List<Finding> ofCategory(List<Finding> findings, Category category) {
        return findings.stream().filter(f -> f.category() == category).toList();
    }

    private static Set<String> evidenceWithPrefix(List<Finding> findings, String prefix) {
        return findings.stream()
                .flatMap(f -> f.evidence().stream())
                .filter(e -> e.startsWith(prefix))
                .collect(Collectors.toSet());
    }

    private static String evidenceValue(Finding finding, String prefix) {
        return finding.evidence().stream()
                .filter(e -> e.startsWith(prefix))
                .map(e -> e.substring(prefix.length()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("нет " + prefix + " в " + finding));
    }
}
