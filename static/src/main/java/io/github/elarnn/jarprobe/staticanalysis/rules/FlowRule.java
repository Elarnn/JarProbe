/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.staticanalysis.rules;

import io.github.elarnn.jarprobe.core.*;
import io.github.elarnn.jarprobe.staticanalysis.*;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.*;
import java.util.*;

/** Intra-method producer graph. No class loading, even for reference type merges. */
public final class FlowRule implements StaticRule {
    private static final Set<String> SINK = Set.of("send","sendAsync","write","exec","start","defineClass","defineHiddenClass");
    private static final Set<String> READ = Set.of("readAllBytes", "readString", "readAllLines");
    private static String api(MethodInsnNode m) { return m.owner + "." + m.name; }

    @Override public List<Finding> checkClass(ClassEntry entry) {
        List<Finding> out = new ArrayList<>();
        for (MethodNode m : entry.classNode().methods) {
            boolean source = false, sink = false;
            for (var i : m.instructions) if (i instanceof MethodInsnNode call) {
                source |= READ.contains(call.name) || call.name.equals("openStream")
                        || call.name.equals("getInputStream") || call.name.equals("getAccessToken");
                sink |= SINK.contains(call.name);
            }
            if (!source || !sink) continue;
            if ((long)m.instructions.size() * (m.maxLocals + m.maxStack + 1) > 2_000_000) {
                out.add(limited(entry,m));
                continue;
            }
            try {
                inspect(entry, m, out);
            } catch (AnalyzerException | RuntimeException ignored) {
                out.add(limited(entry,m));
            }
        }
        return out;
    }

    private static Finding limited(ClassEntry e, MethodNode m) {
        return Findings.inClass(Category.OBFUSCATION, RiskLevel.MEDIUM, e, m,
                Lang.t("Incomplete data flow analysis", "Неполный анализ потока данных"), List.of("flow=incomplete"));
    }

    private static void inspect(ClassEntry entry, MethodNode m, List<Finding> out) throws AnalyzerException {
        var interpreter = new SourceInterpreter(Opcodes.ASM9) {
            @Override public SourceValue copyOperation(AbstractInsnNode i, SourceValue v) { return v; }
        };
        var frames = new Analyzer<>(interpreter).analyze(entry.classNode().name, m);
        var graph = new Graph(m, frames);
        Set<AbstractInsnNode> downloads = new HashSet<>();
        Set<AbstractInsnNode> networkArchives = new HashSet<>();
        Set<LabelNode> targets = new HashSet<>();
        for (var node : m.instructions) {
            if (node instanceof JumpInsnNode j) targets.add(j.label);
            if (node instanceof LookupSwitchInsnNode j) { targets.addAll(j.labels); targets.add(j.dflt); }
            if (node instanceof TableSwitchInsnNode j) { targets.addAll(j.labels); targets.add(j.dflt); }
        }
        for (var handler : m.tryCatchBlocks) targets.add(handler.handler);
        for (int i = 0; i < frames.length; i++) {
            if (m.instructions.get(i) instanceof JumpInsnNode || targets.contains(m.instructions.get(i))) {
                downloads.clear();
                networkArchives.clear();
            }
            if (frames[i] == null || !(m.instructions.get(i) instanceof MethodInsnNode call)) continue;
            String name = api(call);
            if ((call.name.equals("defineClass") || call.name.equals("defineHiddenClass"))
                    && (call.desc.endsWith(")Ljava/lang/Class;") || call.desc.endsWith(")Ljava/lang/invoke/MethodHandles$Lookup;"))) {
                Type[] args = Type.getArgumentTypes(call.desc);
                for (int index=0; index<args.length; index++) {
                    if (args[index].getDescriptor().equals("[B") && graph.depends(graph.arg(call,index),graph::remoteBytes)) {
                        out.add(Findings.inClass(Category.CLASS_LOADING,RiskLevel.HIGH,entry,m,
                                Lang.t("Network bytes supplied to a class definition API",
                                        "Байты из сети передаются в API определения класса"),
                                List.of("chain=NETWORK_CLASS","hypothesis=DOWNLOADER")));
                        break;
                    }
                }
            }
            if (name.equals("java/nio/file/Files.copy") && call.desc.startsWith("(Ljava/io/InputStream;Ljava/nio/file/Path;")
                    && graph.depends(graph.arg(call,0), Graph::networkStream)) {
                var path = graph.arg(call,1);
                if (path.insns.size() == 1) downloads.add(path.insns.iterator().next());
            }
            if (name.equals("java/lang/Runtime.exec") && call.desc.startsWith("(Ljava/lang/String;")
                    && graph.depends(graph.arg(call,0), downloads::contains)) {
                out.add(Findings.inClass(Category.PROCESS,RiskLevel.HIGH,entry,m,
                        Lang.t("A network stream is copied to the path used by exec", "Путь назначения сетевой загрузки передан в exec"),
                        List.of("chain=DOWNLOAD_EXEC","hypothesis=DOWNLOADER")));
            }
            boolean http = name.equals("java/net/http/HttpClient.send") || name.equals("java/net/http/HttpClient.sendAsync");
            if (name.equals("java/util/zip/ZipOutputStream.<init>") && graph.networkOutput(graph.arg(call,0))) {
                networkArchives.addAll(graph.receiver(call).insns);
            }
            boolean stream = call.desc.startsWith("([B") && (
                    name.equals("java/io/OutputStream.write") && graph.networkOutput(graph.receiver(call))
                    || name.equals("java/util/zip/ZipOutputStream.write")
                    && graph.depends(graph.receiver(call), networkArchives::contains));
            if (!http && !stream) continue;
            var payload = graph.arg(call,0);
            boolean file = graph.sent(payload, http, graph::sensitiveRead);
            boolean token = graph.sent(payload, http, x -> x instanceof MethodInsnNode a && a.name.equals("getAccessToken"));
            if (file || (token && (stream || graph.depends(payload, Graph::webhook)))) {
                out.add(Findings.inClass(Category.NETWORK,RiskLevel.CRITICAL,entry,m,
                        Lang.t("Sensitive data flows into a network request", "Чувствительные данные попадают в сетевой запрос"),
                        List.of("chain=SECRET_SEND","hypothesis=STEALER","sourceKind=" + (file ? "file" : "token"))));
                return;
            }
        }
    }

    private record Graph(MethodNode method, Frame<SourceValue>[] frames) {
        SourceValue arg(MethodInsnNode call,int n) {
            var frame = frames[method.instructions.indexOf(call)];
            return frame.getStack(frame.getStackSize() - Type.getArgumentCount(call.desc) + n);
        }
        SourceValue receiver(MethodInsnNode call) { return arg(call,-1); }

        static boolean networkStream(AbstractInsnNode i) {
            return i instanceof MethodInsnNode a && Set.of("java/net/URL.openStream","java/net/URLConnection.getInputStream",
                    "java/net/HttpURLConnection.getInputStream","java/net/Socket.getInputStream").contains(api(a));
        }
        boolean remoteBytes(AbstractInsnNode x) {
            return x instanceof MethodInsnNode a && api(a).equals("java/io/InputStream.readAllBytes")
                    && depends(receiver(a), Graph::networkStream);
        }
        static boolean webhook(AbstractInsnNode i) {
            return i instanceof LdcInsnNode x && x.cst instanceof String text && text.contains("/api/webhooks/");
        }
        boolean sensitiveRead(AbstractInsnNode i) {
            return i instanceof MethodInsnNode a && a.owner.equals("java/nio/file/Files") && READ.contains(a.name)
                    && depends(arg(a,0), x -> x instanceof LdcInsnNode literal && literal.cst instanceof String text
                    && SensitivePathRule.DEFAULT_PATTERNS.stream().anyMatch(p -> p.pattern().matcher(text).find()));
        }

        boolean networkOutput(SourceValue value) {
            return depends(value, x -> x instanceof MethodInsnNode a &&
                    Set.of("java/net/Socket.getOutputStream","java/net/URLConnection.getOutputStream",
                            "javax/net/ssl/HttpsURLConnection.getOutputStream","javax/net/ssl/SSLSocket.getOutputStream",
                            "java/net/HttpURLConnection.getOutputStream").contains(api(a)));
        }

        boolean sent(SourceValue value, boolean http, java.util.function.Predicate<AbstractInsnNode> source) {
            if (!http) return depends(value,source);
            return depends(value,x -> x instanceof MethodInsnNode a &&
                    Set.of("java/net/http/HttpRequest$Builder.POST","java/net/http/HttpRequest$Builder.PUT").contains(api(a))
                    && depends(arg(a,0),source));
        }

        // Restrict propagation to transformations. Arbitrary calls may discard their arguments.
        boolean depends(SourceValue value, java.util.function.Predicate<AbstractInsnNode> match) {
            var pending = new ArrayDeque<>(value.insns);
            var seen = new HashSet<AbstractInsnNode>();
            while (!pending.isEmpty() && seen.size() < 128) {
                var x = pending.remove();
                if (!seen.add(x)) continue;
                if (match.test(x)) return true;
                var frame = frames[method.instructions.indexOf(x)];
                int count;
                if (x instanceof MethodInsnNode a && Set.of("java/nio/file/Path","java/nio/file/Paths",
                        "java/net/http/HttpRequest","java/net/http/HttpRequest$Builder","java/net/http/HttpRequest$BodyPublishers",
                        "java/net/URI","java/util/Base64$Encoder","java/lang/String","java/util/Objects").contains(a.owner)
                        && Set.of("get","of","resolve","toString","getBytes","ofString","ofByteArray","POST","PUT",
                        "header","setHeader","timeout","build","newBuilder","uri","create","encode","encodeToString","requireNonNull","concat","valueOf").contains(a.name)) {
                    count = Type.getArgumentCount(a.desc) + (a.getOpcode() == Opcodes.INVOKESTATIC ? 0 : 1);
                } else if (x instanceof MethodInsnNode decoder && api(decoder).equals("java/util/Base64$Decoder.decode")
                        && decoder.desc.equals("([B)[B")) {
                    count = 1;
                } else if (x instanceof InvokeDynamicInsnNode d && d.bsm.getOwner().equals("java/lang/invoke/StringConcatFactory")) {
                    count = Type.getArgumentCount(d.desc);
                } else if (x.getOpcode() == Opcodes.CHECKCAST) count = 1;
                else continue;
                for (int j=1;j<=count;j++) pending.addAll(frame.getStack(frame.getStackSize()-j).insns);
            }
            return false;
        }
    }
}
