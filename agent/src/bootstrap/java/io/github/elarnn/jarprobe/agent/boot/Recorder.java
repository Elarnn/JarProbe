/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.agent.boot;

import java.io.IOException;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.OpenOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Receiver of the agent's events. Goes onto the bootstrap classpath (see JarProbeAgent),
 * so it is visible to the instrumented JDK classes, which are themselves loaded by the
 * bootstrap loader and cannot see the agent's ordinary classes.
 *
 * Every event is printed to the console and, if an output file is set, written to it
 * in the core finding format (Finding) - JSON Lines, one finding per line. The JSON
 * is built by hand: only JDK classes are visible here, and Jackson must not be dragged into
 * the JVM under inspection (version conflict with the application itself, whose reflection we intercept).
 *
 * Lambdas are deliberately not used here: linking invokedynamic itself calls
 * reflection and class loading, i.e. the intercepted methods, and before the RECORDING flag
 * is set that would lead to recursion.
 */
public final class Recorder {

    private static final ThreadLocal<Boolean> RECORDING = new ThreadLocal<>();
    private static final String SELF_PACKAGE = "io.github.elarnn.jarprobe.agent";
    private static final String AGENT_PACKAGE = SELF_PACKAGE + ".";
    private static final String BOOT_PACKAGE = SELF_PACKAGE + ".boot.";
    private static final String DUMP_DIR = "jarprobe-dumps";
    private static final String CHILD_SUFFIX = ",child=1";
    private static final int RANDOM_ACCESS_READ_WRITE = 2;
    private static final char[] HEX = "0123456789abcdef".toCharArray();
    private static final AtomicLong DUMP_COUNTER = new AtomicLong();
    // "property|class.method": a property read in a loop is reported once per call site.
    private static final Set<String> REPORTED_PROPERTY_READS = ConcurrentHashMap.newKeySet();
    private static final Set<String> FILE_ENTRY_POINTS = Set.of(
            "java.io.FileInputStream.open",
            "java.io.FileOutputStream.open",
            "java.io.RandomAccessFile.open",
            "java.nio.file.Files.newInputStream",
            "java.nio.file.Files.newOutputStream",
            "java.nio.file.Files.newByteChannel"
    );

    // The category and risk values match the names of the Category and RiskLevel enums from core.
    private static final String NETWORK = "NETWORK";
    private static final String FILE = "FILE";
    private static final String PROCESS = "PROCESS";
    private static final String CLASS_LOADING = "CLASS_LOADING";
    private static final String REFLECTION = "REFLECTION";
    private static final String ANALYSIS_EVASION = "ANALYSIS_EVASION";
    private static final String LOW = "LOW";
    private static final String MEDIUM = "MEDIUM";
    private static final String HIGH = "HIGH";

    private static final Object OUTPUT_LOCK = new Object();
    private static OutputStream output;

    // "Forced execution" label (stage 8): if set, every event gets evidence trigger=<label>,
    // so the report can tell behavior we provoked ourselves from natural behavior.
    private static volatile String trigger;

    // Process (stage 12): every event is signed with pid, parent pid and role (main process or child JVM).
    private static volatile long pid = -1;
    private static volatile long parentPid = -1;
    private static volatile boolean childProcess;
    // What to add to the java/javaw command launched by the code under inspection so the child JVM also runs under the agent.
    private static volatile String childAgentSpec;
    private static volatile String agentMarker;
    private static volatile String ownJar;
    private static volatile String ownMainClass;
    // The language of the descriptions (lang=ru of the agent); the scanner shows them as they are.
    private static volatile boolean russian;

    private Recorder() {
    }

    /**
     * Information about the current process and how to pass the agent on to child JVMs. Called by the agent before the hooks are installed.
     *
     * @param childAgentSpec the -javaagent:... value for child JVMs; null - do not pass on
     * @param agentMarker    part of the agent.jar path used to recognize that the agent is already attached (JAVA_TOOL_OPTIONS, arguments)
     */
    public static void configureProcess(boolean child, String childAgentSpec, String agentMarker) {
        ProcessHandle self = ProcessHandle.current();
        pid = self.pid();
        java.util.Optional<ProcessHandle> parent = self.parent();
        parentPid = parent.isPresent() ? parent.get().pid() : -1;
        childProcess = child;
        Recorder.childAgentSpec = childAgentSpec;
        Recorder.agentMarker = agentMarker == null ? null : agentMarker.toLowerCase(java.util.Locale.ROOT);
        // sun.java.command: "app.jar args..." for -jar or "main.Class args...".
        String command = System.getProperty("sun.java.command");
        if (command != null) {
            int jarEnd = command.toLowerCase(java.util.Locale.ROOT).indexOf(".jar");
            if (jarEnd >= 0) {
                ownJar = normalize(command.substring(0, jarEnd + ".jar".length()), null);
            } else {
                int space = command.indexOf(' ');
                ownMainClass = space < 0 ? command : command.substring(0, space);
            }
        }
    }

    public static void setRussian(boolean on) {
        russian = on;
    }

    private static String text(String en, String ru) {
        return russian ? ru : en;
    }

    /** Marks the following events as forced (forced method call, time shift); null - remove the label. */
    public static void setTrigger(String label) {
        trigger = label;
    }

    public static String trigger() {
        return trigger;
    }

    /**
     * Opens the findings file for appending: child JVMs under the same agent write to it too, so the file
     * is not truncated. Each finding is written with a single write call - lines from different processes do not mix.
     * Called by the agent before the hooks are installed.
     */
    public static void openOutput(Path file) throws IOException {
        Path parent = file.toAbsolutePath().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        synchronized (OUTPUT_LOCK) {
            output = Files.newOutputStream(file, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        }
    }

    public static void onConnect(Object target, SocketAddress address) {
        if (!enter()) {
            return;
        }
        try {
            String host;
            int port;
            if (address instanceof InetSocketAddress inet) {
                host = inet.getHostString();
                port = inet.getPort();
            } else {
                host = String.valueOf(address);
                port = -1;
            }
            emit("NETWORK_CONNECT", NETWORK, MEDIUM, text("Network connection to ", "Сетевое подключение к ") + host + ":" + port,
                    List.of("impl=" + target.getClass().getName(), "host=" + host, "port=" + port),
                    applicationFrames(Thread.currentThread().getStackTrace()));
        } catch (RuntimeException e) {
            warn(e);
        } finally {
            exit();
        }
    }

    public static void onFileOpen(String path, String mode) {
        if (!enter()) {
            return;
        }
        try {
            reportFileAccess(mode, path);
        } catch (RuntimeException e) {
            warn(e);
        } finally {
            exit();
        }
    }

    public static void onRandomAccessFileOpen(String path, int mode) {
        if (!enter()) {
            return;
        }
        try {
            reportFileAccess((mode & RANDOM_ACCESS_READ_WRITE) != 0 ? "READ_WRITE" : "READ", path);
        } catch (RuntimeException e) {
            warn(e);
        } finally {
            exit();
        }
    }

    public static void onChannelOpen(Path path, OpenOption[] options) {
        onFileOpenNio(path, channelMode(options));
    }

    // Files.newByteChannel defaults to READ unless WRITE or APPEND is present.
    static String channelMode(OpenOption[] options) {
        if (options == null) {
            return "CHANNEL";
        }
        boolean read = false;
        boolean write = false;
        for (OpenOption option : options) {
            if (!(option instanceof StandardOpenOption)) {
                return "CHANNEL";
            }
            read |= option == StandardOpenOption.READ;
            write |= option == StandardOpenOption.WRITE || option == StandardOpenOption.APPEND;
        }
        if (!write) {
            return "READ";
        }
        return read ? "READ_WRITE" : "WRITE";
    }

    public static void onFileOpenNio(Path path, String mode) {
        if (!enter()) {
            return;
        }
        try {
            reportFileAccess(mode, String.valueOf(path));
        } catch (RuntimeException e) {
            warn(e);
        } finally {
            exit();
        }
    }

    public static void onProcessStart(ProcessBuilder builder) {
        if (!enter()) {
            return;
        }
        try {
            List<String> command = new ArrayList<>(builder.command());
            StackTraceElement[] stack = Thread.currentThread().getStackTrace();
            if (isSelfRelaunch(builder, command)) {
                report(stack, "SELF_RELAUNCH", PROCESS, HIGH,
                        text("Self-relaunch in a new JVM: ", "Самоперезапуск в новой JVM: ") + String.join(" ", command), List.of("command=" + command));
            } else {
                report(stack, "PROCESS_START", PROCESS, HIGH,
                        text("Process start: ", "Запуск процесса: ") + String.join(" ", command), List.of("command=" + command));
            }
            if (isProcessListing(command)) {
                report(stack, "PROCESS_LIST", ANALYSIS_EVASION, HIGH,
                        text("Listing the processes (tasklist) — this is how running analysis tools are looked for",
                                "Получение списка процессов (tasklist) — так ищут запущенные инструменты анализа"),
                        List.of("command=" + command));
            }
            // The event is recorded with the command exactly as the code under inspection wrote it; the agent is added afterwards.
            if (!calledFromAgent(stack)) {
                injectAgent(builder, command);
            }
        } catch (RuntimeException e) {
            warn(e);
        } finally {
            exit();
        }
    }

    /**
     * A read of os.name, java.vm.name or java.vm.vendor by the code under inspection (see EnvironmentProbe).
     *
     * @param returnedValue what the code got: differs from realValue if "hide the virtual machine" is enabled
     */
    public static void onEnvironmentProperty(String key, String realValue, String returnedValue) {
        if (!enter()) {
            return;
        }
        try {
            StackTraceElement[] stack = Thread.currentThread().getStackTrace();
            if (calledFromAgent(stack)) {
                return;
            }
            List<StackTraceElement> frames = applicationFrames(stack);
            if (frames.isEmpty()) {
                return;
            }
            StackTraceElement origin = frames.get(0);
            if (!REPORTED_PROPERTY_READS.add(key + "|" + origin.getClassName() + "." + origin.getMethodName())) {
                return;
            }
            boolean hidden = EnvironmentProbe.isHideVm();
            boolean substituted = !String.valueOf(realValue).equals(String.valueOf(returnedValue));
            List<String> details = new ArrayList<>();
            details.add("property=" + key);
            details.add("value=" + realValue);
            if (hidden) {
                details.add("returned=" + returnedValue);
            }
            emit("ENV_PROPERTY_READ", ANALYSIS_EVASION, LOW, text("Environment check: reading ", "Проверка окружения: чтение ") + key + " = "
                    + realValue + (substituted ? text(" (the code got the substituted value ",
                    " (код получил подменённое значение ") + returnedValue + ")" : ""), details, frames);
        } catch (RuntimeException e) {
            warn(e);
        } finally {
            exit();
        }
    }

    /** tasklist anywhere in the command, including cmd /c "tasklist /fo csv" and a full path to tasklist.exe. */
    static boolean isProcessListing(List<String> command) {
        for (String argument : command) {
            for (String word : argument.split("[\\s\"']+")) {
                int slash = Math.max(word.lastIndexOf('/'), word.lastIndexOf('\\'));
                String name = word.substring(slash + 1).toLowerCase(java.util.Locale.ROOT);
                if (name.equals("tasklist") || name.equals("tasklist.exe")) {
                    return true;
                }
            }
        }
        return false;
    }

    /** java/javaw with -jar pointing at this same jar (or with this same main class): the program launches itself. */
    private static boolean isSelfRelaunch(ProcessBuilder builder, List<String> command) {
        if (!isJavaLauncher(command)) {
            return false;
        }
        int jarFlag = command.indexOf("-jar");
        if (jarFlag >= 0 && jarFlag + 1 < command.size() && ownJar != null) {
            java.io.File directory = builder.directory();
            return ownJar.equals(normalize(command.get(jarFlag + 1), directory));
        }
        return ownMainClass != null && jarFlag < 0 && command.contains(ownMainClass);
    }

    /**
     * The child JVM must run under the same agent. Normally JAVA_TOOL_OPTIONS inherited from the
     * environment attaches it; if the environment is cleared or has no agent, -javaagent is added to the command arguments.
     */
    private static void injectAgent(ProcessBuilder builder, List<String> command) {
        String spec = childAgentSpec;
        String marker = agentMarker;
        if (spec == null || marker == null || !isJavaLauncher(command)) {
            return;
        }
        String toolOptions = builder.environment().get("JAVA_TOOL_OPTIONS");
        if (toolOptions != null && toolOptions.toLowerCase(java.util.Locale.ROOT).contains(marker)) {
            // The main process was started without child=1: the inherited string would make the child JVM a "main" one.
            String rootSpec = spec.endsWith(CHILD_SUFFIX) ? spec.substring(0, spec.length() - CHILD_SUFFIX.length()) : null;
            if (rootSpec != null && toolOptions.contains(rootSpec) && !toolOptions.contains(spec)) {
                builder.environment().put("JAVA_TOOL_OPTIONS", toolOptions.replace(rootSpec, spec));
            }
            return;
        }
        for (String argument : command) {
            if (argument.startsWith("-javaagent:") && argument.toLowerCase(java.util.Locale.ROOT).contains(marker)) {
                return;
            }
        }
        command.add(1, spec);
        builder.command(command);
    }

    private static boolean isJavaLauncher(List<String> command) {
        if (command.isEmpty()) {
            return false;
        }
        String executable = command.get(0);
        int slash = Math.max(executable.lastIndexOf('/'), executable.lastIndexOf('\\'));
        String name = executable.substring(slash + 1).toLowerCase(java.util.Locale.ROOT);
        return name.equals("java") || name.equals("java.exe") || name.equals("javaw") || name.equals("javaw.exe");
    }

    private static String normalize(String path, java.io.File baseDirectory) {
        try {
            Path resolved = Path.of(path);
            if (!resolved.isAbsolute() && baseDirectory != null) {
                resolved = baseDirectory.toPath().resolve(resolved);
            }
            return resolved.toAbsolutePath().normalize().toString().toLowerCase(java.util.Locale.ROOT);
        } catch (InvalidPathException e) {
            return path.toLowerCase(java.util.Locale.ROOT);
        }
    }

    public static void onDefineClassBytes(ClassLoader loader, String name, byte[] bytes, int off, int len) {
        if (!enter()) {
            return;
        }
        try {
            // With invalid bounds the JDK itself throws and the class is not defined.
            boolean validRange = bytes != null && off >= 0 && len >= 0 && off <= bytes.length - len;
            if (validRange && !isBuiltinLoader(loader)) {
                reportClassDefine(loader, name, Arrays.copyOfRange(bytes, off, off + len));
            }
        } catch (RuntimeException e) {
            warn(e);
        } finally {
            exit();
        }
    }

    public static void onDefineClassBuffer(ClassLoader loader, String name, ByteBuffer buffer) {
        if (!enter()) {
            return;
        }
        try {
            if (!isBuiltinLoader(loader)) {
                ByteBuffer copy = buffer.duplicate();
                byte[] bytes = new byte[copy.remaining()];
                copy.get(bytes);
                reportClassDefine(loader, name, bytes);
            }
        } catch (RuntimeException e) {
            warn(e);
        } finally {
            exit();
        }
    }

    public static void onLookupDefineClass(byte[] bytes) {
        if (!enter()) {
            return;
        }
        try {
            reportClassDefine(null, null, bytes.clone());
        } catch (RuntimeException e) {
            warn(e);
        } finally {
            exit();
        }
    }

    public static void onReflectiveInvoke(Method method) {
        if (!enter()) {
            return;
        }
        try {
            String target = method.getDeclaringClass().getName() + "." + method.getName();
            reportDirectCall("REFLECTION_INVOKE", text("Method call through reflection: ", "Вызов метода через рефлексию: ") + target,
                    List.of("target=" + target));
        } catch (RuntimeException e) {
            warn(e);
        } finally {
            exit();
        }
    }

    public static void onClassForName(String name) {
        if (!enter()) {
            return;
        }
        try {
            reportDirectCall("REFLECTION_FOR_NAME", text("Loading a class by name: ", "Загрузка класса по имени: ") + name, List.of("name=" + name));
        } catch (RuntimeException e) {
            warn(e);
        } finally {
            exit();
        }
    }

    private static void reportFileAccess(String mode, String path) {
        StackTraceElement[] stack = Thread.currentThread().getStackTrace();
        if (isJdkFile(path) || isNestedFileAccess(stack)) {
            return;
        }
        String description = switch (mode) {
            case "READ" -> text("Reading the file ", "Чтение файла ") + path;
            case "WRITE" -> text("Writing to the file ", "Запись в файл ") + path;
            case "READ_WRITE" -> text("Opening the file for reading and writing ", "Открытие файла на чтение и запись ")
                    + path;
            default -> text("Opening the file ", "Открытие файла ") + path;
        };
        report(stack, "FILE_" + mode, FILE, LOW, description, List.of("path=" + path));
    }

    /** The event is recorded if the stack contains code of the application under inspection and the agent did not cause it. */
    private static void report(StackTraceElement[] stack, String type, String category, String risk,
                               String description, List<String> details) {
        if (calledFromAgent(stack)) {
            return;
        }
        List<StackTraceElement> frames = applicationFrames(stack);
        if (!frames.isEmpty()) {
            emit(type, category, risk, description, withVia(details, stack), frames);
        }
    }

    /** The event is recorded only if the intercepted method is called directly from the code under inspection, not from the JDK. */
    private static void reportDirectCall(String type, String description, List<String> details) {
        StackTraceElement[] stack = Thread.currentThread().getStackTrace();
        if (calledFromAgent(stack)) {
            return;
        }
        int callerIndex = hookedMethodIndex(stack) + 1;
        if (callerIndex < stack.length && !isNoise(stack[callerIndex].getClassName())) {
            emit(type, REFLECTION, LOW, description, withVia(details, stack), applicationFrames(stack));
        }
    }

    private static void reportClassDefine(ClassLoader loader, String name, byte[] bytes) {
        StackTraceElement[] stack = Thread.currentThread().getStackTrace();
        if (calledFromAgent(stack)) {
            return;
        }
        List<StackTraceElement> frames = applicationFrames(stack);
        if (frames.isEmpty()) {
            return;
        }
        String via = hookedMethod(stack);
        String description = russian
                ? (name == null ? "Определение класса без имени" : "Определение класса " + name) + " в рантайме через " + via
                : (name == null ? "Definition of a class without a name" : "Definition of the class " + name)
                        + " at runtime through " + via;
        emit("CLASS_DEFINE", CLASS_LOADING, HIGH, description, List.of(
                "name=" + (name == null ? "?" : name),
                "loader=" + (loader == null ? "-" : loader.getClass().getName()),
                "via=" + via,
                "dump=" + dump(name, bytes)), frames);
    }

    private static List<String> withVia(List<String> details, StackTraceElement[] stack) {
        List<String> result = new ArrayList<>(details);
        result.add("via=" + hookedMethod(stack));
        return result;
    }

    private static void emit(String type, String category, String risk, String description,
                             List<String> details, List<StackTraceElement> frames) {
        String time = Instant.now().toString();
        List<String> stackLines = new ArrayList<>(frames.size());
        for (StackTraceElement frame : frames) {
            stackLines.add(frame.getClassName() + "." + frame.getMethodName()
                    + "(" + frame.getFileName() + ":" + frame.getLineNumber() + ")");
        }

        StringBuilder console = new StringBuilder("[jarprobe] ").append(type);
        for (String detail : details) {
            console.append(' ').append(detail);
        }
        console.append(" time=").append(time);
        for (String line : stackLines) {
            console.append(System.lineSeparator()).append("    at ").append(line);
        }

        List<String> evidence = new ArrayList<>();
        evidence.add("event=" + type);
        evidence.add("pid=" + pid);
        evidence.add("ppid=" + parentPid);
        evidence.add("role=" + (childProcess ? "child" : "main"));
        evidence.addAll(details);
        String currentTrigger = trigger;
        if (currentTrigger != null) {
            evidence.add("trigger=" + currentTrigger);
        }
        evidence.add("time=" + time);
        for (String line : stackLines) {
            evidence.add("at " + line);
        }
        // The finding's class and method are the frame of the inspected code closest to the intercepted call.
        StackTraceElement origin = frames.isEmpty() ? null : frames.get(0);
        String json = jsonLine(category, risk,
                origin == null ? null : origin.getClassName(),
                origin == null ? null : origin.getMethodName(),
                description, evidence);

        synchronized (OUTPUT_LOCK) {
            System.out.println(console);
            if (output != null) {
                try {
                    // flush after every line: if the process is killed, what has been written is not lost.
                    output.write((json + "\n").getBytes(StandardCharsets.UTF_8));
                    output.flush();
                } catch (IOException e) {
                    System.err.println("[jarprobe] could not write a finding: " + e);
                }
            }
        }
    }

    static String jsonLine(String category, String risk, String className, String methodName,
                           String description, List<String> evidence) {
        StringBuilder json = new StringBuilder(256);
        json.append("{\"source\":\"DYNAMIC\",\"category\":");
        appendJsonString(json, category);
        json.append(",\"risk\":");
        appendJsonString(json, risk);
        json.append(",\"className\":");
        appendJsonString(json, className);
        json.append(",\"methodName\":");
        appendJsonString(json, methodName);
        json.append(",\"description\":");
        appendJsonString(json, description);
        json.append(",\"evidence\":[");
        for (int i = 0; i < evidence.size(); i++) {
            if (i > 0) {
                json.append(',');
            }
            appendJsonString(json, evidence.get(i));
        }
        return json.append("]}").toString();
    }

    private static void appendJsonString(StringBuilder json, String value) {
        if (value == null) {
            json.append("null");
            return;
        }
        json.append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> json.append("\\\"");
                case '\\' -> json.append("\\\\");
                case '\n' -> json.append("\\n");
                case '\r' -> json.append("\\r");
                case '\t' -> json.append("\\t");
                default -> {
                    if (c < 0x20) {
                        json.append("\\u00").append(HEX[c >> 4]).append(HEX[c & 0xF]);
                    } else {
                        json.append(c);
                    }
                }
            }
        }
        json.append('"');
    }

    private static boolean enter() {
        if (RECORDING.get() != null) {
            return false;
        }
        RECORDING.set(Boolean.TRUE);
        return true;
    }

    private static void exit() {
        RECORDING.remove();
    }

    /** The JDK itself reads its own configs (conf/net.properties, security, etc.) - that is not behavior of the code under inspection. */
    private static boolean isJdkFile(String path) {
        String javaHome = System.getProperty("java.home");
        if (path == null || javaHome == null) {
            return false;
        }
        try {
            return Path.of(path).toAbsolutePath().normalize().startsWith(Path.of(javaHome).toAbsolutePath().normalize());
        } catch (InvalidPathException e) {
            return false;
        }
    }

    /**
     * The file was opened not directly by the code under inspection but from inside another intercepted file API
     * (Files.newInputStream calls Files.newByteChannel - the event is already recorded) or by the JDK
     * class loading mechanism (reading .class from a classpath folder, URLClassLoader - it is covered by CLASS_DEFINE).
     */
    private static boolean isNestedFileAccess(StackTraceElement[] stack) {
        for (int i = hookedMethodIndex(stack) + 1; i < stack.length; i++) {
            String className = stack[i].getClassName();
            if (!isNoise(className)) {
                return false;
            }
            if (className.startsWith("jdk.internal.loader.")
                    || FILE_ENTRY_POINTS.contains(className + "." + stack[i].getMethodName())) {
                return true;
            }
        }
        return false;
    }

    /** Ordinary class loading from the classpath goes through the JDK built-in loaders - it is not dynamic loading. */
    private static boolean isBuiltinLoader(ClassLoader loader) {
        return loader.getClass().getName().startsWith("jdk.internal.");
    }

    private static boolean calledFromAgent(StackTraceElement[] stack) {
        for (StackTraceElement element : stack) {
            String className = element.getClassName();
            if (className.startsWith(AGENT_PACKAGE) && !className.startsWith(BOOT_PACKAGE)) {
                return true;
            }
        }
        return false;
    }

    private static int hookedMethodIndex(StackTraceElement[] stack) {
        int i = 0;
        while (i < stack.length
                && (stack[i].getClassName().equals("java.lang.Thread") || stack[i].getClassName().startsWith(BOOT_PACKAGE))) {
            i++;
        }
        return i;
    }

    private static String hookedMethod(StackTraceElement[] stack) {
        int index = hookedMethodIndex(stack);
        return index < stack.length ? stack[index].getClassName() + "." + stack[index].getMethodName() : "?";
    }

    private static boolean isNoise(String className) {
        return className.startsWith("java.")
                || className.startsWith("jdk.")
                || className.startsWith("sun.")
                || className.startsWith(SELF_PACKAGE);
    }

    private static List<StackTraceElement> applicationFrames(StackTraceElement[] stack) {
        List<StackTraceElement> frames = new ArrayList<>();
        for (StackTraceElement element : stack) {
            if (!isNoise(element.getClassName())) {
                frames.add(element);
            }
        }
        return frames;
    }

    private static String dump(String name, byte[] bytes) {
        try {
            Path dir = Path.of(DUMP_DIR);
            Files.createDirectories(dir);
            Path file = dir.resolve(safeFileName(name) + "-" + DUMP_COUNTER.incrementAndGet() + ".class");
            Files.write(file, bytes);
            return file.toAbsolutePath().toString();
        } catch (IOException e) {
            return text("not saved (", "не сохранён (") + e.getMessage() + ")";
        }
    }

    private static String safeFileName(String name) {
        if (name == null) {
            return "unnamed";
        }
        StringBuilder result = new StringBuilder(name.length());
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            boolean allowed = Character.isLetterOrDigit(c) || c == '.' || c == '$' || c == '_' || c == '-';
            result.append(allowed ? c : '_');
        }
        return result.toString();
    }

    private static void warn(RuntimeException e) {
        System.err.println("[jarprobe] recorder error: " + e);
    }
}
