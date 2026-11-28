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
        findings.add(Findings.inClass(api.category(), risk(api.category()), entry, method, description, evidence));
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
