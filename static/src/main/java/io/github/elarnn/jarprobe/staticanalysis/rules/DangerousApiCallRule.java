/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.staticanalysis.rules;

import io.github.elarnn.jarprobe.core.Category;
import io.github.elarnn.jarprobe.core.Finding;
import io.github.elarnn.jarprobe.core.Lang;
import io.github.elarnn.jarprobe.core.RiskLevel;
import io.github.elarnn.jarprobe.staticanalysis.ClassEntry;
import io.github.elarnn.jarprobe.staticanalysis.Findings;
import io.github.elarnn.jarprobe.staticanalysis.StaticRule;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Calls of dangerous APIs - the same categories the agent intercepts: network, files, processes,
 * dynamic class loading, reflection. Both direct calls and method references are taken into account:
 * Runtime.getRuntime()::exec compiles to an invokedynamic with a handle to Runtime.exec.
 */
public final class DangerousApiCallRule implements StaticRule {

    private record Api(String owner, String name, Category category, String english, String russian) {

        String description() {
            return Lang.t(english, russian);
        }
    }

    private static final Api DEFINE_CLASS = new Api("java/lang/ClassLoader", "defineClass",
            Category.CLASS_LOADING, "defining a class from bytes at runtime",
            "определение класса из байтов в рантайме");

    private static final Map<String, Api> APIS = index(
            new Api("java/net/Socket", "<init>", Category.NETWORK, "creating a network socket",
                    "создание сетевого сокета"),
            new Api("java/net/Socket", "connect", Category.NETWORK, "connecting a socket", "подключение сокета"),
            new Api("java/nio/channels/SocketChannel", "open", Category.NETWORK, "opening a network channel",
                    "открытие сетевого канала"),
            new Api("java/nio/channels/SocketChannel", "connect", Category.NETWORK, "connecting a network channel",
                    "подключение сетевого канала"),
            new Api("java/net/URL", "openConnection", Category.NETWORK, "a connection to a URL", "соединение по URL"),
            new Api("java/net/URL", "openStream", Category.NETWORK, "downloading data from a URL",
                    "загрузка данных по URL"),
            new Api("java/net/http/HttpClient", "send", Category.NETWORK, "an HTTP request", "HTTP-запрос"),
            new Api("java/net/http/HttpClient", "sendAsync", Category.NETWORK, "an HTTP request", "HTTP-запрос"),
            new Api("java/net/DatagramSocket", "send", Category.NETWORK, "sending a UDP packet", "отправка UDP-пакета"),

            new Api("java/io/FileInputStream", "<init>", Category.FILE, "reading a file", "чтение файла"),
            new Api("java/io/FileReader", "<init>", Category.FILE, "reading a file", "чтение файла"),
            new Api("java/io/FileOutputStream", "<init>", Category.FILE, "writing to a file", "запись в файл"),
            new Api("java/io/FileWriter", "<init>", Category.FILE, "writing to a file", "запись в файл"),
            new Api("java/io/RandomAccessFile", "<init>", Category.FILE, "random access to a file",
                    "произвольный доступ к файлу"),
            files("newInputStream", "reading a file", "чтение файла"),
            files("newBufferedReader", "reading a file", "чтение файла"),
            files("newByteChannel", "opening a file", "открытие файла"),
            files("readAllBytes", "reading a file", "чтение файла"),
            files("readString", "reading a file", "чтение файла"),
            files("readAllLines", "reading a file", "чтение файла"),
            files("lines", "reading a file", "чтение файла"),
            files("newOutputStream", "writing to a file", "запись в файл"),
            files("newBufferedWriter", "writing to a file", "запись в файл"),
            files("write", "writing to a file", "запись в файл"),
            files("writeString", "writing to a file", "запись в файл"),
            files("copy", "copying a file", "копирование файла"),

            new Api("java/lang/ProcessBuilder", "start", Category.PROCESS, "starting a process", "запуск процесса"),
            new Api("java/lang/Runtime", "exec", Category.PROCESS, "starting a process", "запуск процесса"),

            new Api("java/lang/invoke/MethodHandles$Lookup", "defineClass", Category.CLASS_LOADING,
                    "defining a class from bytes at runtime", "определение класса из байтов в рантайме"),
            new Api("java/lang/invoke/MethodHandles$Lookup", "defineHiddenClass", Category.CLASS_LOADING,
                    "defining a hidden class from bytes at runtime",
                    "определение скрытого класса из байтов в рантайме"),
            new Api("java/net/URLClassLoader", "<init>", Category.CLASS_LOADING, "a class loader for URLs",
                    "загрузчик классов по URL"),
            new Api("java/net/URLClassLoader", "newInstance", Category.CLASS_LOADING, "a class loader for URLs",
                    "загрузчик классов по URL"),

            new Api("java/lang/reflect/Method", "invoke", Category.REFLECTION, "a method call through reflection",
                    "вызов метода через рефлексию"),
            new Api("java/lang/Class", "forName", Category.REFLECTION, "loading a class by name",
                    "загрузка класса по имени")
    );

    @Override
    public List<Finding> checkClass(ClassEntry entry) {
        List<Finding> findings = new ArrayList<>();
        for (MethodNode method : entry.classNode().methods) {
            for (AbstractInsnNode insn : method.instructions) {
                if (insn instanceof MethodInsnNode call) {
                    report(entry, method, insn, call.owner, call.name, call.desc, false, findings);
                } else if (insn instanceof InvokeDynamicInsnNode indy) {
                    for (Object arg : indy.bsmArgs) {
                        if (arg instanceof Handle handle) {
                            report(entry, method, insn, handle.getOwner(), handle.getName(), handle.getDesc(), true,
                                    findings);
                        }
                    }
                }
            }
        }
        return findings;
    }

    private static void report(ClassEntry entry, MethodNode method, AbstractInsnNode insn, String owner,
                               String name, String desc, boolean methodReference, List<Finding> findings) {
        Api api = find(owner, name, desc);
        if (api == null) {
            return;
        }
        List<String> evidence = new ArrayList<>();
        evidence.add("api=" + Type.getObjectType(api.owner()).getClassName() + "." + api.name());
        if (!owner.equals(api.owner())) {
            evidence.add("owner=" + Type.getObjectType(owner).getClassName());
        }
        evidence.add("descriptor=" + desc);
        Findings.addLine(evidence, insn);

        String simpleOwner = Findings.shortName(api.owner());
        String call = "<init>".equals(api.name()) ? "new " + simpleOwner + "()" : simpleOwner + "." + api.name() + "()";
        String description = (methodReference ? Lang.t("A reference to ", "Ссылка на ") : Lang.t("A call to ", "Вызов "))
                + call + Lang.t(" - ", " — ") + api.description();
        RiskLevel level = risk(api.category());
        if (!methodReference && owner.equals("java/lang/Runtime") && name.equals("exec")
                && desc.startsWith("([Ljava/lang/String;)") && desktopTool(insn)) {
            level = RiskLevel.MEDIUM;
            evidence.add("context=desktopUtility");
        }
        if (!methodReference && owner.equals("java/net/URL") && name.equals("openStream")
                && releaseLookup(insn)) {
            level = RiskLevel.LOW;
            evidence.add("context=releaseMetadata");
        }
        if (owner.equals("java/net/URLClassLoader") && !methodReference && localFileUrl(insn, desc)) {
            level = RiskLevel.MEDIUM;
            evidence.add("urlSource=File.toURI");
            description += Lang.t(" (URL from a file path)", " (URL из пути к файлу)");
        }
        findings.add(Findings.inClass(api.category(), level, entry, method, description, evidence));
        if (owner.equals("java/lang/Runtime") && name.equals("exec") && desc.startsWith("([Ljava/lang/String;)")
                && writtenScript(insn)) {
            findings.add(Findings.inClass(Category.PROCESS, RiskLevel.CRITICAL, entry, method,
                    Lang.t("Code writes a file and passes the same path to a script interpreter",
                            "Код записывает файл и передаёт тот же путь интерпретатору скриптов"),
                    List.of("chain=WRITE_SCRIPT_EXEC")));
        }
    }

    /** Only a single-element array whose sole store comes from File.toURI().toURL(). */
    private static boolean localFileUrl(AbstractInsnNode call, String descriptor) {
        int depth = Type.getArgumentTypes(descriptor).length - 1;
        if (depth < 0) {
            return false;
        }
        AbstractInsnNode array = ValueOrigin.of(call, depth);
        if (!(array instanceof TypeInsnNode type) || type.getOpcode() != Opcodes.ANEWARRAY
                || !"java/net/URL".equals(type.desc) || !opcode(ValueOrigin.of(array, 0), Opcodes.ICONST_1)) {
            return false;
        }
        AbstractInsnNode url = null;
        for (AbstractInsnNode p = array.getNext(); p != null && p != call; p = p.getNext()) {
            if (p.getOpcode() == Opcodes.AASTORE) {
                if (url != null || ValueOrigin.of(p, 2) != array || !opcode(ValueOrigin.of(p, 1), Opcodes.ICONST_0)) {
                    return false;
                }
                url = ValueOrigin.of(p, 0);
            }
        }
        // Kotlin often caches the file URL in a field just before constructing the array.
        if (url instanceof FieldInsnNode field && field.getOpcode() == Opcodes.GETFIELD) {
            url = null;
            for (AbstractInsnNode p = array.getPrevious(); p != null; p = p.getPrevious()) {
                if (p instanceof org.objectweb.asm.tree.JumpInsnNode || p instanceof MethodInsnNode) {
                    break;
                }
                if (p instanceof FieldInsnNode store && p.getOpcode() == Opcodes.PUTFIELD
                        && store.owner.equals(field.owner) && store.name.equals(field.name)) {
                    if (ValueOrigin.of(store, 1) instanceof VarInsnNode a
                            && ValueOrigin.of(field, 0) instanceof VarInsnNode b && a.var == b.var) {
                        url = ValueOrigin.of(store, 0);
                    }
                    break;
                }
            }
        }
        return isCall(url, "java/net/URI", "toURL") && isCall(ValueOrigin.of(url, 0), "java/io/File", "toURI");
    }

    /** Only the literal receiver URL of a release metadata read. A download chain still scores separately. */
    private static boolean releaseLookup(AbstractInsnNode call) {
        var url = ValueOrigin.of(call,0);
        if (!isCall(url,"java/net/URI","toURL")) return false;
        var create = ValueOrigin.of(url,0);
        if (!isCall(create,"java/net/URI","create") || !(ValueOrigin.of(create,0) instanceof LdcInsnNode x)
                || !(x.cst instanceof String text)) return false;
        return text.matches("https://api[.]github[.]com/repos/[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+/releases/latest")
                || text.matches("https://api[.]modrinth[.]com/v2/project/[A-Za-z0-9_-]+/version");
    }

    private static boolean desktopTool(AbstractInsnNode exec) {
        var array = ValueOrigin.of(exec,0);
        if (!(array instanceof TypeInsnNode type) || type.getOpcode() != Opcodes.ANEWARRAY
                || !"java/lang/String".equals(type.desc)) return false;
        int n = 0;
        for (var p = array.getNext(); p != null && p != exec; p = p.getNext()) {
            if (p instanceof org.objectweb.asm.tree.JumpInsnNode || p instanceof MethodInsnNode
                    || p instanceof org.objectweb.asm.tree.FrameNode || p.getOpcode() == Opcodes.ASTORE) return false;
            if (p.getOpcode() != Opcodes.AASTORE) continue;
            if (n > 4 || !opcode(ValueOrigin.of(p,1),Opcodes.ICONST_0+n) || ValueOrigin.of(p,2) != array) return false;
            if (n++ == 0 && (!(ValueOrigin.of(p,0) instanceof LdcInsnNode x)
                    || !("lspci".equals(x.cst) || "xdg-open".equals(x.cst)))) return false;
        }
        return n >= 2 && opcode(ValueOrigin.of(array,0),Opcodes.ICONST_0+n);
    }

    private static boolean writtenScript(AbstractInsnNode exec) {
        AbstractInsnNode array = ValueOrigin.of(exec, 0);
        if (!(array instanceof TypeInsnNode type) || !"java/lang/String".equals(type.desc)
                || type.getOpcode() != Opcodes.ANEWARRAY) {
            return false;
        }
        boolean interpreter = false;
        // Only accept a direct invocation with no intervening branch or overwrite of an argument.
        int nextIndex = 0;
        AbstractInsnNode path = null;
        for (AbstractInsnNode p = array.getNext(); p != null && p != exec; p = p.getNext()) {
            if (p.getOpcode() != Opcodes.AASTORE) {
                continue;
            }
            if (nextIndex > 5 || !opcode(ValueOrigin.of(p, 1), Opcodes.ICONST_0 + nextIndex++)
                    || ValueOrigin.of(p, 2) != array) {
                return false;
            }
            AbstractInsnNode value = ValueOrigin.of(p, 0);
            if (opcode(ValueOrigin.of(p, 1), Opcodes.ICONST_0)) {
                interpreter = value instanceof LdcInsnNode literal && literal.cst instanceof String command
                        && (command.equalsIgnoreCase("wscript.exe") || command.equalsIgnoreCase("cscript.exe"));
            } else if (isCall(value, "java/nio/file/Path", "toString")) {
                path = ValueOrigin.of(value, 0);
            }
        }
        if (!interpreter || path == null || !opcode(ValueOrigin.of(array, 0), Opcodes.ICONST_0 + nextIndex)) {
            return false;
        }
        for (AbstractInsnNode p = array.getPrevious(); p != null && p != path; p = p.getPrevious()) {
            if (p instanceof org.objectweb.asm.tree.JumpInsnNode) {
                return false;
            }
            if (isCall(p, "java/nio/file/Files", "write") && ValueOrigin.of(p, 2) == path) {
                return true;
            }
        }
        return false;
    }

    private static boolean opcode(AbstractInsnNode node, int opcode) {
        return node != null && node.getOpcode() == opcode;
    }

    private static boolean isCall(AbstractInsnNode node, String owner, String name) {
        return node instanceof MethodInsnNode call && owner.equals(call.owner) && name.equals(call.name);
    }

    private static Api find(String owner, String name, String desc) {
        Api api = APIS.get(owner + "." + name);
        // defineClass is protected: a ClassLoader subclass calls it on itself, and javac writes the subclass
        // itself as the owner. So we recognize it by signature: bytes/ByteBuffer -> Class.
        if (api == null && "defineClass".equals(name) && desc.endsWith(")Ljava/lang/Class;")
                && (desc.contains("[B") || desc.contains("Ljava/nio/ByteBuffer;"))) {
            api = DEFINE_CLASS;
        }
        return api;
    }

    /** The same base levels as the agent's - so static and dynamic results are comparable. */
    private static RiskLevel risk(Category category) {
        return switch (category) {
            case PROCESS, CLASS_LOADING -> RiskLevel.HIGH;
            case NETWORK -> RiskLevel.MEDIUM;
            default -> RiskLevel.LOW;
        };
    }

    private static Api files(String name, String english, String russian) {
        return new Api("java/nio/file/Files", name, Category.FILE, english, russian);
    }

    private static Map<String, Api> index(Api... apis) {
        Map<String, Api> result = new LinkedHashMap<>();
        for (Api api : apis) {
            result.put(api.owner() + "." + api.name(), api);
        }
        return Map.copyOf(result);
    }
}
