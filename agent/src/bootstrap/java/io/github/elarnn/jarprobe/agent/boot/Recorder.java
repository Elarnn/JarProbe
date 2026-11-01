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
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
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
    private static final int RANDOM_ACCESS_READ_WRITE = 2;
    private static final char[] HEX = "0123456789abcdef".toCharArray();
    private static final AtomicLong DUMP_COUNTER = new AtomicLong();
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
    private static final String LOW = "LOW";
    private static final String MEDIUM = "MEDIUM";
    private static final String HIGH = "HIGH";

    private static final Object OUTPUT_LOCK = new Object();
    private static OutputStream output;

    // "Forced execution" label (stage 8): if set, every event gets evidence trigger=<label>,
    // so the report can tell behavior we provoked ourselves from natural behavior.
    private static volatile String trigger;

    private Recorder() {
    }

    /** Marks the following events as forced (forced method call, time shift); null - remove the label. */
    public static void setTrigger(String label) {
        trigger = label;
    }

    public static String trigger() {
        return trigger;
    }

    /** Opens (overwrites) the findings file. Called by the agent before the hooks are installed. */
    public static void openOutput(Path file) throws IOException {
        Path parent = file.toAbsolutePath().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        synchronized (OUTPUT_LOCK) {
            output = Files.newOutputStream(file);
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
            emit("NETWORK_CONNECT", NETWORK, MEDIUM, "Сетевое подключение к " + host + ":" + port,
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
            List<String> command = builder.command();
            report(Thread.currentThread().getStackTrace(), "PROCESS_START", PROCESS, HIGH,
                    "Запуск процесса: " + String.join(" ", command), List.of("command=" + command));
        } catch (RuntimeException e) {
            warn(e);
        } finally {
            exit();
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
            reportDirectCall("REFLECTION_INVOKE", "Вызов метода через рефлексию: " + target,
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
            reportDirectCall("REFLECTION_FOR_NAME", "Загрузка класса по имени: " + name, List.of("name=" + name));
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
            case "READ" -> "Чтение файла " + path;
            case "WRITE" -> "Запись в файл " + path;
            case "READ_WRITE" -> "Открытие файла на чтение и запись " + path;
            default -> "Открытие файла " + path;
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
        String description = (name == null ? "Определение класса без имени" : "Определение класса " + name)
                + " в рантайме через " + via;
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
                    System.err.println("[jarprobe] не удалось записать находку: " + e);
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
            return "не сохранён (" + e.getMessage() + ")";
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
        System.err.println("[jarprobe] ошибка рекордера: " + e);
    }
}
