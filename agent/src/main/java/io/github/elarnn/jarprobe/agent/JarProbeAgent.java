package io.github.elarnn.jarprobe.agent;

import io.github.elarnn.jarprobe.agent.boot.Recorder;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.jar.JarFile;

/**
 * Entry point of the Java agent. Started both on static attach (-javaagent, premain)
 * and on dynamic attach (Attach API, agentmain).
 */
public final class JarProbeAgent {

    private static final String BOOT_JAR_RESOURCE = "/boot/jarprobe-boot.jar";

    // Classes that may already be loaded by the time the agent starts. The load
    // hook will not fire for them, so they have to be explicitly rebuilt via retransformClasses.
    private static final Set<String> RETRANSFORM_TARGETS = Set.of(
            "java.net.Socket",
            "sun.nio.ch.SocketChannelImpl",
            "java.io.FileInputStream",
            "java.io.FileOutputStream",
            "java.io.RandomAccessFile",
            "java.nio.file.Files",
            "java.lang.ProcessBuilder",
            "java.lang.ClassLoader",
            "java.lang.invoke.MethodHandles$Lookup",
            "java.lang.reflect.Method",
            "java.lang.Class"
    );

    private JarProbeAgent() {
    }

    public static void premain(String agentArgs, Instrumentation instrumentation) throws IOException {
        install(agentArgs, instrumentation);
    }

    public static void agentmain(String agentArgs, Instrumentation instrumentation) throws IOException {
        install(agentArgs, instrumentation);
    }

    private static void install(String agentArgs, Instrumentation instrumentation) throws IOException {
        Path output = parseOutput(agentArgs);
        // Recorder is called from the instrumented bytecode of JDK classes (Socket, ClassLoader, etc.).
        // Those classes are loaded by the bootstrap loader (loader == null) and can resolve calls only
        // to classes visible to that same bootstrap loader. The agent's ordinary classes are loaded by the system
        // loader, so a call from Socket would fail with NoClassDefFoundError.
        // appendToBootstrapClassLoaderSearch adds a separate jar with a single Recorder
        // to the bootstrap classpath, so both JDK classes and the agent's ordinary code see the same class.
        appendBootstrapRecorder(instrumentation);

        // The file is opened before the hooks are installed so the agent's own writes do not end up in the events.
        // Recorder can only be used after appendBootstrapRecorder: before that no loader will find it.
        if (output != null) {
            Recorder.openOutput(output);
            System.err.println("[jarprobe] output=" + output.toAbsolutePath());
        }

        List<ClassFileTransformer> transformers = List.of(
                new NetworkTransformer(),
                new FileTransformer(),
                new ProcessTransformer(),
                new ClassLoadingTransformer(),
                new ReflectionTransformer()
        );
        for (ClassFileTransformer transformer : transformers) {
            instrumentation.addTransformer(transformer, true);
        }
        retransformAlreadyLoaded(instrumentation);
    }

    /** Agent argument: output=&lt;path to the findings file&gt;. Without the argument, events are only printed to the console. */
    static Path parseOutput(String agentArgs) {
        if (agentArgs == null || agentArgs.isBlank()) {
            return null;
        }
        String prefix = "output=";
        if (!agentArgs.startsWith(prefix) || agentArgs.length() == prefix.length()) {
            throw new IllegalArgumentException(
                    "Неверный аргумент агента: \"" + agentArgs + "\". Ожидается output=<путь к файлу>");
        }
        return Path.of(agentArgs.substring(prefix.length()));
    }

    private static void appendBootstrapRecorder(Instrumentation instrumentation) throws IOException {
        Path tempJar = Files.createTempFile("jarprobe-boot-", ".jar");
        tempJar.toFile().deleteOnExit();
        try (InputStream in = JarProbeAgent.class.getResourceAsStream(BOOT_JAR_RESOURCE)) {
            if (in == null) {
                throw new IOException("Не найден встроенный ресурс " + BOOT_JAR_RESOURCE);
            }
            try (OutputStream out = Files.newOutputStream(tempJar)) {
                in.transferTo(out);
            }
        }
        instrumentation.appendToBootstrapClassLoaderSearch(new JarFile(tempJar.toFile()));
    }

    private static void retransformAlreadyLoaded(Instrumentation instrumentation) {
        for (Class<?> loadedClass : instrumentation.getAllLoadedClasses()) {
            if (RETRANSFORM_TARGETS.contains(loadedClass.getName()) && instrumentation.isModifiableClass(loadedClass)) {
                try {
                    instrumentation.retransformClasses(loadedClass);
                } catch (Throwable e) {
                    // A single failed retransformation (for example, VerifyError) must not bring down the whole agent.
                    System.err.println("[jarprobe] не удалось пересобрать " + loadedClass.getName() + ": " + e);
                }
            }
        }
    }
}
