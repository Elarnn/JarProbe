package io.github.elarnn.jarprobe.staticanalysis;

import io.github.elarnn.jarprobe.core.Category;
import io.github.elarnn.jarprobe.core.Finding;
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
        return findings;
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
            findings.add(diagnostic(RiskLevel.LOW, location,
                    "Файл больше " + (MAX_ENTRY_BYTES >> 20) + " МБ — не сканировался"));
            return;
        }

        boolean classExtension = name.endsWith(".class");
        if (classExtension || startsWith(content, CLASS_MAGIC)) {
            if (!classExtension) {
                findings.add(diagnostic(RiskLevel.HIGH, location,
                        "Байткод класса спрятан в файле без расширения .class"));
            }
            scanClass(location, content, findings);
        } else if (startsWith(content, ZIP_MAGIC)) {
            if (depth >= MAX_DEPTH) {
                findings.add(diagnostic(RiskLevel.MEDIUM, location,
                        "Архивы вложены глубже " + MAX_DEPTH + " уровней — дальше не сканировалось"));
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
            findings.add(diagnostic(RiskLevel.MEDIUM, location, "Класс не удалось разобрать: " + e));
            return;
        }
        ClassEntry entry = new ClassEntry(location, classNode);
        for (StaticRule rule : rules) {
            findings.addAll(rule.checkClass(entry));
        }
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
        return new Finding(Source.STATIC, Category.OBFUSCATION, risk, null, null, description,
                List.of("location=" + location));
    }
}
