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
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * A listening socket on localhost. Malware uses it as a lock: the second copy fails to take the port
 * and quits, so only one instance keeps working. By itself the thing is harmless - the risk is low,
 * it matters only next to other findings.
 */
public final class LocalServerSocketRule implements StaticRule {

    private static final Set<String> LOOPBACK_NAMES = Set.of("127.0.0.1", "localhost", "::1", "0:0:0:0:0:0:0:1");

    @Override
    public List<Finding> checkClass(ClassEntry entry) {
        List<Finding> findings = new ArrayList<>();
        for (MethodNode method : entry.classNode().methods) {
            MethodInsnNode listen = null;
            String loopback = null;
            for (AbstractInsnNode insn : method.instructions) {
                if (insn instanceof MethodInsnNode call && listen == null && isListen(call)) {
                    listen = call;
                } else if (insn instanceof MethodInsnNode call && loopback == null && isLoopbackCall(call)) {
                    loopback = "InetAddress.getLoopbackAddress()";
                } else if (insn instanceof LdcInsnNode ldc && loopback == null
                        && ldc.cst instanceof String text && LOOPBACK_NAMES.contains(text)) {
                    loopback = text;
                }
            }
            if (listen != null && loopback != null) {
                List<String> evidence = new ArrayList<>();
                evidence.add("api=" + Findings.shortName(listen.owner) + "."
                        + ("<init>".equals(listen.name) ? "new" : listen.name) + "()");
                evidence.add("address=" + loopback);
                Findings.addLine(evidence, listen);
                findings.add(Findings.inClass(Category.NETWORK, RiskLevel.LOW, entry, method,
                        Lang.t("A listening socket on localhost (" + loopback + ") - this is how a program keeps "
                                        + "itself from being started a second time",
                                "Слушающий сокет на localhost (" + loopback + ") — так программа не даёт запустить "
                                        + "себя второй раз"), evidence));
            }
        }
        return findings;
    }

    private static boolean isListen(MethodInsnNode call) {
        return switch (call.owner + "." + call.name) {
            case "java/net/ServerSocket.<init>", "java/net/ServerSocket.bind",
                 "java/nio/channels/ServerSocketChannel.bind",
                 "java/nio/channels/AsynchronousServerSocketChannel.bind" -> true;
            default -> false;
        };
    }

    private static boolean isLoopbackCall(MethodInsnNode call) {
        return "java/net/InetAddress".equals(call.owner) && "getLoopbackAddress".equals(call.name);
    }
}
