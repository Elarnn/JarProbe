/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.agent;

import io.github.elarnn.jarprobe.agent.boot.EnvironmentProbe;
import io.github.elarnn.jarprobe.agent.boot.Recorder;
import io.github.elarnn.jarprobe.agent.boot.TimeProvider;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
        Options options = parseOptions(agentArgs);
        // Recorder is called from the instrumented bytecode of JDK classes (Socket, ClassLoader, etc.).
        // Those classes are loaded by the bootstrap loader (loader == null) and can resolve calls only
        // to classes visible to that same bootstrap loader. The agent's ordinary classes are loaded by the system
        // loader, so a call from Socket would fail with NoClassDefFoundError.
        // appendToBootstrapClassLoaderSearch adds a separate jar with Recorder/TimeProvider
        // to the bootstrap classpath - then both JDK classes and ordinary agent code see the same classes.
        appendBootstrapRecorder(instrumentation);

        // The file is opened before the hooks are installed so the agent's own writes do not end up in the events.
        // Recorder can only be used after appendBootstrapRecorder: before that no loader will find it.
        Path agentJar = agentJarPath();
        Recorder.configureProcess(options.child, childAgentSpec(agentJar, agentArgs, options),
                agentJar == null ? null : agentJar.toString());
        if (options.output != null) {
            Recorder.openOutput(options.output);
            System.err.println("[jarprobe] output=" + options.output.toAbsolutePath());
        }

        // The language of the event descriptions: the scanner passes lang=ru when its report is in Russian.
        Recorder.setRussian(options.russian);
        // "Hide the virtual machine" (stage 13) is set before PropertyTransformer is installed, like the time shift.
        EnvironmentProbe.setHideVm(options.hideVm);
        if (options.hideVm) {
            System.err.println("[jarprobe] hideVm=1");
        }
        List<ClassFileTransformer> transformers = new ArrayList<>(List.of(
                new NetworkTransformer(),
                new FileTransformer(),
                new ProcessTransformer(),
                new ClassLoadingTransformer(),
                new ReflectionTransformer(),
                new PropertyTransformer()
        ));
        if (options.timeShiftMillis != 0) {
            // The shift is enabled before the transformer is installed so redirected calls see the offset right away.
            TimeProvider.setOffsetMillis(options.timeShiftMillis);
            transformers.add(new TimeShiftTransformer());
            System.err.println("[jarprobe] timeShift=" + options.timeShiftMillis + "ms");
        }
        // Forced-execution label (stage 8): explicit from trigger=, otherwise a run with a time shift is forced by itself.
        String triggerLabel = options.trigger != null ? options.trigger : (options.timeShiftMillis != 0 ? "timeShift" : null);
        if (triggerLabel != null) {
            Recorder.setTrigger(triggerLabel);
        }
        for (ClassFileTransformer transformer : transformers) {
            instrumentation.addTransformer(transformer, true);
        }
        retransformAlreadyLoaded(instrumentation);
        if (!options.child) {
            System.err.println("[jarprobe] agent-ready");
        }
    }

    /** Parsed agent arguments; child means a child JVM launched by the code under inspection. */
    record Options(Path output, long timeShiftMillis, String trigger, boolean child, boolean hideVm, boolean russian) {
    }

    /** Path to the agent.jar the agent was started from; null if it could not be determined. */
    private static Path agentJarPath() {
        try {
            return Path.of(JarProbeAgent.class.getProtectionDomain().getCodeSource().getLocation().toURI())
                    .toAbsolutePath();
        } catch (Exception e) {
            return null;
        }
    }

    /** -javaagent for child JVMs: the same jar, the same arguments (findings file, time shift, label) and child=1. */
    static String childAgentSpec(Path agentJar, String agentArgs, Options options) {
        if (agentJar == null) {
            return null;
        }
        StringBuilder spec = new StringBuilder("-javaagent:").append(agentJar).append('=');
        if (agentArgs != null && !agentArgs.isBlank()) {
            spec.append(agentArgs.trim()).append(options.child ? "" : ",child=1");
        } else {
            spec.append("child=1");
        }
        return spec.toString();
    }

    /**
     * Agent arguments: key=value pairs separated by commas, for example
     * output=&lt;path to the findings file&gt;,timeShift=&lt;time shift in ms&gt;,trigger=&lt;label&gt;,hideVm=1,lang=ru,child=1.
     * The agent adds child=1 to child JVMs itself. Paths containing commas are not supported (they do not occur in practice).
     */
    static Options parseOptions(String agentArgs) {
        if (agentArgs == null || agentArgs.isBlank()) {
            return new Options(null, 0, null, false, false, false);
        }
        Map<String, String> values = new LinkedHashMap<>();
        for (String token : agentArgs.split(",")) {
            if (token.isBlank()) {
                continue;
            }
            int eq = token.indexOf('=');
            if (eq <= 0 || eq == token.length() - 1) {
                throw new IllegalArgumentException("Invalid agent argument: \"" + token
                        + "\". Expected key=value (output=..., timeShift=..., trigger=..., hideVm=1, lang=ru)");
            }
            values.put(token.substring(0, eq).trim(), token.substring(eq + 1).trim());
        }
        Path output = null;
        long timeShiftMillis = 0;
        String trigger = null;
        boolean child = false;
        boolean hideVm = false;
        boolean russian = false;
        for (Map.Entry<String, String> entry : values.entrySet()) {
            switch (entry.getKey()) {
                case "output" -> output = Path.of(entry.getValue());
                case "timeShift" -> timeShiftMillis = parseMillis(entry.getValue());
                case "trigger" -> trigger = entry.getValue();
                case "child" -> child = isEnabled(entry.getValue());
                case "hideVm" -> hideVm = isEnabled(entry.getValue());
                case "lang" -> russian = entry.getValue().equalsIgnoreCase("ru");
                default -> throw new IllegalArgumentException("Unknown agent argument: " + entry.getKey());
            }
        }
        return new Options(output, timeShiftMillis, trigger, child, hideVm, russian);
    }

    private static boolean isEnabled(String value) {
        return value.equals("1") || value.equals("true");
    }

    private static long parseMillis(String value) {
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("timeShift must be a whole number of milliseconds: " + value);
        }
    }

    private static void appendBootstrapRecorder(Instrumentation instrumentation) throws IOException {
        Path tempJar = Files.createTempFile("jarprobe-boot-", ".jar");
        tempJar.toFile().deleteOnExit();
        try (InputStream in = JarProbeAgent.class.getResourceAsStream(BOOT_JAR_RESOURCE)) {
            if (in == null) {
                throw new IOException("Built-in resource not found: " + BOOT_JAR_RESOURCE);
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
                    System.err.println("[jarprobe] could not retransform " + loadedClass.getName() + ": " + e);
                }
            }
        }
    }
}
