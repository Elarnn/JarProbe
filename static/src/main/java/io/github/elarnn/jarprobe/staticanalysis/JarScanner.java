/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.staticanalysis;

import io.github.elarnn.jarprobe.core.Category;
import io.github.elarnn.jarprobe.core.Finding;
import io.github.elarnn.jarprobe.core.Lang;
import io.github.elarnn.jarprobe.core.RiskLevel;
import io.github.elarnn.jarprobe.core.Source;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.ClassNode;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;

/**
 * Walks the jar recursively, including nested archives, and runs every class and resource through the rules.
 * The code is not executed - only the bytecode is read.
 */
public final class JarScanner {

    static final int MAX_DEPTH = 8;
    static final int MAX_ENTRY_BYTES = 64 * 1024 * 1024;

    // Exact DebugProbesKt.bin resources from org.jetbrains.kotlinx:kotlinx-coroutines-core-jvm.
    private static final Set<String> DEBUG_PROBES = Set.of(
            "ab6d48d5d868c733cd03345f8aabae3d905bd6f0fc661117a8bdfea6c51b9274", // 1.3.9
            "439c927ce45ff204855d4724d1f877b65b1e6a55cb535b30f749bc56f8983bdd", // 1.4.3
            "2607dd7a7379d775a8b8c011f0336576f57320617e9d6a5e152b52dbcdc9ddae", // 1.5.0
            "cd3da36122413f84be484c77cde4a77729f9e8f81a285408d073300c8385ca3a"); // 1.10.2

    private static boolean knownDebugProbes(String name, byte[] content) {
        if (!"DebugProbesKt.bin".equals(name)) {
            return false;
        }
        try {
            return DEBUG_PROBES.contains(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static final byte[] CLASS_MAGIC = {(byte) 0xCA, (byte) 0xFE, (byte) 0xBA, (byte) 0xBE};
    private static final byte[] ZIP_MAGIC = {'P', 'K', 3, 4};

    private final List<StaticRule> rules;

    public JarScanner(List<StaticRule> rules) {
        this.rules = List.copyOf(rules);
    }

    public static JarScanner withDefaultRules() {
        return new JarScanner(DefaultRules.create());
    }

    public List<Finding> scan(Path jar) throws IOException {
        List<Finding> findings = new ArrayList<>();
        String archive = jar.getFileName().toString();
        // The top jar is read via ZipFile, i.e. by the central directory - the same way the JVM sees it.
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (!entry.isDirectory()) {
                    try (InputStream in = zip.getInputStream(entry)) {
                        scanEntry(archive, entry.getName(), in, 0, findings);
                    }
                }
            }
        }
        return finished(findings);
    }

    /**
     * Individual .class files from a folder are class dumps the agent saved when they were defined at runtime.
     * Files with identical content are processed once.
     */
    public List<Finding> scanClassFiles(Path directory) throws IOException {
        List<Finding> findings = new ArrayList<>();
        if (!Files.isDirectory(directory)) {
            return findings;
        }
        Set<ByteBuffer> seen = new HashSet<>();
        List<Path> classFiles;
        try (Stream<Path> files = Files.list(directory)) {
            classFiles = files.filter(file -> file.toString().endsWith(".class")).sorted().toList();
        }
        for (Path file : classFiles) {
            byte[] content = Files.readAllBytes(file);
            if (seen.add(ByteBuffer.wrap(content))) {
                scanClass(directory.getFileName() + "/" + file.getFileName(), content, findings);
            }
        }
        return finished(findings);
    }

    /** Findings of the rules that count over the whole scan rather than inside one class. */
    private List<Finding> finished(List<Finding> findings) {
        for (StaticRule rule : rules) {
            findings.addAll(rule.finish());
        }
        return findings;
    }

    private void scanNested(String archive, byte[] content, int depth, List<Finding> findings) throws IOException {
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(content))) {
            for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                if (!entry.isDirectory()) {
                    scanEntry(archive, entry.getName(), zip, depth, findings);
                }
            }
        }
    }

    private void scanEntry(String archive, String name, InputStream in, int depth, List<Finding> findings)
            throws IOException {
        String location = archive + "!/" + name;
        // The size limit protects against zip bombs: we read no more than the limit.
        byte[] content = in.readNBytes(MAX_ENTRY_BYTES + 1);
        if (content.length > MAX_ENTRY_BYTES) {
            findings.add(diagnostic(RiskLevel.MEDIUM, location,
                    Lang.t("The file is larger than " + (MAX_ENTRY_BYTES >> 20) + " MB - not scanned",
                            "Файл больше " + (MAX_ENTRY_BYTES >> 20) + " МБ — не сканировался") + " (" + location + ")",
                    List.of("coverage=ENTRY_TOO_LARGE")));
            return;
        }

        boolean classExtension = name.endsWith(".class");
        if (!classExtension && startsWith(content, CLASS_MAGIC) && universalMachO(content)) {
            findings.add(diagnostic(RiskLevel.LOW, location,
                    Lang.t("Universal Mach-O binary, native code not analyzed",
                            "Универсальная библиотека Mach-O, нативный код не анализировался"),
                    List.of("format=mach-o","coverage=NATIVE")));
        } else if (classExtension || startsWith(content, CLASS_MAGIC)) {
            if (!classExtension && !knownDebugProbes(name, content)) {
                findings.add(diagnostic(RiskLevel.HIGH, location,
                        Lang.t("Class bytecode is hidden in a file without the .class extension",
                                "Байткод класса спрятан в файле без расширения .class")));
            }
            scanClass(location, content, findings);
        } else if (startsWith(content, ZIP_MAGIC)) {
            if (depth >= MAX_DEPTH) {
                findings.add(diagnostic(RiskLevel.MEDIUM, location,
                        Lang.t("Archives are nested deeper than " + MAX_DEPTH + " levels - the rest was not scanned",
                                "Архивы вложены глубже " + MAX_DEPTH + " уровней — дальше не сканировалось")));
            } else {
                scanNested(location, content, depth + 1, findings);
            }
        } else {
            ResourceEntry resource = new ResourceEntry(location, name, content);
            for (StaticRule rule : rules) {
                findings.addAll(rule.checkResource(resource));
            }
        }
    }

    private void scanClass(String location, byte[] content, List<Finding> findings) {
        ClassNode classNode = new ClassNode();
        try {
            new ClassReader(content).accept(classNode, ClassReader.SKIP_FRAMES);
        } catch (RuntimeException e) {
            // Corrupted bytecode is a known trick against analyzers; the scanner must not crash on it.
            scanBrokenClass(location, content, e, findings);
            return;
        }
        ClassEntry entry = new ClassEntry(location, classNode);
        for (StaticRule rule : rules) {
            findings.addAll(rule.checkClass(entry));
        }
    }

    /**
     * ASM gave up on the class. A normal compiler does not produce such bytecode, so the file itself is a
     * finding; on top of that we read the constant pool by hand and still run the string rules over it -
     * otherwise breaking one index would be enough to hide every link and path inside the class.
     */
    private void scanBrokenClass(String location, byte[] content, RuntimeException error, List<Finding> findings) {
        ConstantPool pool = ConstantPool.read(content);
        BrokenClassEntry entry = new BrokenClassEntry(location, error.toString(), pool);

        List<String> evidence = new ArrayList<>();
        evidence.add("error=" + error);
        if (pool.majorVersion() > 0) {
            evidence.add("major=" + pool.majorVersion());
        }
        evidence.add("pool=" + (pool.complete() ? Lang.t("parsed", "разобран")
                : pool.strings().isEmpty() ? Lang.t("unreadable", "не читается")
                : Lang.t("partly recovered", "восстановлен частично")));
        evidence.add("strings=" + pool.strings().size());

        boolean tooNew = isUnsupportedVersion(error);
        findings.add(diagnostic(tooNew ? RiskLevel.MEDIUM : RiskLevel.HIGH, location,
                tooNew ? Lang.t("The class was built by a newer Java (major=" + pool.majorVersion()
                                + ") than the analyzer supports - the bytecode was not parsed",
                        "Класс собран более новой версией Java (major=" + pool.majorVersion()
                                + "), чем поддерживает анализатор — байткод не разобран")
                        : Lang.t("The class bytecode is corrupted: the standard parser fails (" + error
                                + "). Only the constant pool was read - this is how code is hidden from analyzers",
                        "Байткод класса испорчен: стандартный разбор не работает (" + error
                                + "). Прочитан только пул констант — так прячут код от анализаторов"),
                evidence));
        for (StaticRule rule : rules) {
            findings.addAll(rule.checkBrokenClass(entry));
        }
    }

    /**
     * A class file newer than the ASM version we bundle is not a trick: it is simply not supported yet.
     * ASM reports exactly this case with that message, so such a class must not be called corrupted.
     */
    private static boolean isUnsupportedVersion(RuntimeException error) {
        return error instanceof IllegalArgumentException && error.getMessage() != null
                && error.getMessage().contains("Unsupported class file major version");
    }

    // Fat Mach-O and JVM class files share CAFEBABE. Validate every slice, not the filename.
    private static boolean universalMachO(byte[] content) {
        if (content.length < 28) return false;
        ByteBuffer b = ByteBuffer.wrap(content);
        int count = b.getInt(4);
        if (count < 1 || count > 32 || 8 + count * 20 > content.length) return false;
        for (int i = 0; i < count; i++) {
            int offset = b.getInt(16 + i * 20);
            int size = b.getInt(20 + i * 20);
            if (size < 28 || offset < 8 + count * 20 || offset > content.length - size) return false;
            int magic = b.getInt(offset);
            if (magic != 0xfeedface && magic != 0xfeedfacf && magic != 0xcefaedfe && magic != 0xcffaedfe)
                return false;
        }
        return true;
    }

    private static boolean startsWith(byte[] content, byte[] magic) {
        if (content.length < magic.length) {
            return false;
        }
        for (int i = 0; i < magic.length; i++) {
            if (content[i] != magic[i]) {
                return false;
            }
        }
        return true;
    }

    private static Finding diagnostic(RiskLevel risk, String location, String description) {
        return diagnostic(risk, location, description, List.of());
    }

    private static Finding diagnostic(RiskLevel risk, String location, String description, List<String> evidence) {
        List<String> all = new ArrayList<>(evidence);
        all.add("location=" + location);
        return new Finding(Source.STATIC, Category.OBFUSCATION, risk, null, null, description, all);
    }
}
