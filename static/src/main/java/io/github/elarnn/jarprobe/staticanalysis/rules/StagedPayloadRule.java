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
import org.objectweb.asm.tree.TypeInsnNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.objectweb.asm.Opcodes.INVOKESPECIAL;
import static org.objectweb.asm.Opcodes.INVOKESTATIC;
import static org.objectweb.asm.Opcodes.NEW;

/**
 * The second stage is usually fetched at an address that is not in the code in plain text: a base64 string
 * is decoded and the result goes into a URL. The rule looks for "decode - address - request" inside one
 * method: if the argument of the address can be traced back to the decoding, that is the whole chain;
 * if the two only live side by side, the finding is weaker.
 */
public final class StagedPayloadRule implements StaticRule {

    private static final int MAX_STEPS = 6;
    private static final String STRING = "java/lang/String";
    private static final String CONCAT_FACTORY = "java/lang/invoke/StringConcatFactory";

    /** Methods that turn bytes or text into other text: the address survives such a step. */
    private static final Set<String> TEXT_STEPS = Set.of(
            "java/lang/String.valueOf", "java/lang/String.trim", "java/lang/String.strip",
            "java/lang/String.concat", "java/lang/String.replace", "java/lang/String.substring",
            "java/lang/String.intern", "java/lang/String.toString", "java/lang/String.format",
            "java/lang/StringBuilder.toString", "java/lang/StringBuffer.toString",
            "java/lang/StringBuilder.append", "java/lang/StringBuffer.append",
            "java/nio/charset/Charset.decode");

    private record Call(MethodInsnNode insn, String what) {
    }

    @Override
    public List<Finding> checkClass(ClassEntry entry) {
        List<Finding> findings = new ArrayList<>();
        for (MethodNode method : entry.classNode().methods) {
            Finding finding = check(entry, method);
            if (finding != null) {
                findings.add(finding);
            }
        }
        return findings;
    }

    private static Finding check(ClassEntry entry, MethodNode method) {
        List<Call> decoders = new ArrayList<>();
        List<Call> addresses = new ArrayList<>();
        List<Call> requests = new ArrayList<>();
        for (AbstractInsnNode insn : method.instructions) {
            if (!(insn instanceof MethodInsnNode call)) {
                continue;
            }
            if (isDecode(call.owner, call.name)) {
                decoders.add(new Call(call, decodeName(call.owner)));
            } else if (isAddress(call.owner, call.name)) {
                addresses.add(new Call(call, Findings.shortName(call.owner) + "." + call.name + "()"));
            } else if (isRequest(call.owner, call.name)) {
                requests.add(new Call(call, Findings.shortName(call.owner) + "." + call.name + "()"));
            }
        }
        if (decoders.isEmpty() || requests.isEmpty()) {
            return null;
        }

        for (Call address : addresses) {
            Call source = tracedDecoder(address.insn(), decoders);
            if (source != null) {
                return finding(entry, method, RiskLevel.HIGH,
                        Lang.t("The request address is built from a base64 string (" + source.what() + " → "
                                        + address.what() + " → " + requests.get(0).what()
                                        + ") - this is how the address of the next stage is hidden",
                                "Адрес запроса собран из base64-строки (" + source.what() + " → " + address.what()
                                        + " → " + requests.get(0).what() + ") — так прячут адрес следующей стадии"),
                        source, address, requests.get(0));
            }
        }
        return finding(entry, method, RiskLevel.MEDIUM,
                Lang.t("Base64 decoding and a network request in one method (" + decoders.get(0).what() + ", "
                                + requests.get(0).what() + ") - looks like downloading the next stage",
                        "Base64-декодирование и сетевой запрос в одном методе (" + decoders.get(0).what() + ", "
                                + requests.get(0).what() + ") — похоже на загрузку следующей стадии"),
                decoders.get(0), addresses.isEmpty() ? null : addresses.get(0), requests.get(0));
    }

    private static Finding finding(ClassEntry entry, MethodNode method, RiskLevel risk, String description,
                                   Call decode, Call address, Call request) {
        List<String> evidence = new ArrayList<>();
        evidence.add("decode=" + decode.what());
        if (address != null) {
            evidence.add("address=" + address.what());
        }
        evidence.add("request=" + request.what());
        Findings.addLine(evidence, request.insn());
        return Findings.inClass(Category.NETWORK, risk, entry, method, description, evidence);
    }

    /** The call whose result became the address, if it is a decoding; otherwise null. */
    private static Call tracedDecoder(MethodInsnNode address, List<Call> decoders) {
        // The address is the last argument of the call: for URI.create and new URL(String) it is the only one.
        return reaches(ValueOrigin.of(address, 0), decoders, 0);
    }

    /** Walks the value back through string operations until it reaches a decoding or an unknown step. */
    private static Call reaches(AbstractInsnNode origin, List<Call> decoders, int step) {
        if (origin == null || step >= MAX_STEPS) {
            return null;
        }
        if (origin instanceof MethodInsnNode call) {
            for (Call decoder : decoders) {
                if (decoder.insn() == call) {
                    return decoder;
                }
            }
            if (!TEXT_STEPS.contains(call.owner + "." + call.name)) {
                return null;
            }
            return inArguments(call, slots(call), decoders, step + 1);
        }
        if (origin instanceof InvokeDynamicInsnNode indy && isConcat(indy)) {
            // "http://" + host: the pieces are the arguments of the call site, any of them may be the decoded one.
            return inArguments(indy, Type.getArgumentTypes(indy.desc).length, decoders, step + 1);
        }
        if (origin instanceof TypeInsnNode allocation && origin.getOpcode() == NEW) {
            // new String(decoded) and new String(decoded, UTF_8): the bytes are not always the top of the stack.
            MethodInsnNode constructor = constructorOf(allocation);
            return constructor == null ? null : inArguments(constructor, slots(constructor), decoders, step + 1);
        }
        return null;
    }

    /** Depth is counted in stack slots, which is enough here: such calls take references and ints. */
    private static Call inArguments(AbstractInsnNode call, int slots, List<Call> decoders, int step) {
        for (int depth = 0; depth < slots; depth++) {
            Call hit = reaches(ValueOrigin.of(call, depth), decoders, step);
            if (hit != null) {
                return hit;
            }
        }
        return null;
    }

    /** Arguments of the call plus the receiver: a text step may be hidden in either. */
    private static int slots(MethodInsnNode call) {
        int arguments = Type.getArgumentTypes(call.desc).length;
        return call.getOpcode() == INVOKESTATIC ? arguments : arguments + 1;
    }

    /** The constructor call that belongs to this NEW; nested objects of the same type are skipped. */
    private static MethodInsnNode constructorOf(TypeInsnNode allocation) {
        int pending = 0;
        for (AbstractInsnNode insn = allocation.getNext(); insn != null; insn = insn.getNext()) {
            if (insn.getOpcode() == NEW && ((TypeInsnNode) insn).desc.equals(allocation.desc)) {
                pending++;
            } else if (insn.getOpcode() == INVOKESPECIAL && insn instanceof MethodInsnNode call
                    && call.owner.equals(allocation.desc) && "<init>".equals(call.name)) {
                if (pending == 0) {
                    return call;
                }
                pending--;
            }
        }
        return null;
    }

    private static boolean isConcat(InvokeDynamicInsnNode indy) {
        Handle bootstrap = indy.bsm;
        return bootstrap != null && CONCAT_FACTORY.equals(bootstrap.getOwner());
    }

    private static boolean isDecode(String owner, String name) {
        return ("java/util/Base64$Decoder".equals(owner) && "decode".equals(name))
                || ("javax/xml/bind/DatatypeConverter".equals(owner) && "parseBase64Binary".equals(name))
                || ("java/util/HexFormat".equals(owner) && "parseHex".equals(name));
    }

    private static String decodeName(String owner) {
        return "java/util/HexFormat".equals(owner) ? "HexFormat.parseHex()" : "Base64.getDecoder().decode()";
    }

    private static boolean isAddress(String owner, String name) {
        if ("java/net/URL".equals(owner) && ("<init>".equals(name) || "of".equals(name))) {
            return true;
        }
        return "java/net/URI".equals(owner) && ("<init>".equals(name) || "create".equals(name));
    }

    private static boolean isRequest(String owner, String name) {
        return switch (owner + "." + name) {
            case "java/net/URL.openStream", "java/net/URL.openConnection", "java/net/URL.getContent",
                 "java/net/URLConnection.getInputStream", "java/net/HttpURLConnection.getInputStream",
                 "java/net/http/HttpClient.send", "java/net/http/HttpClient.sendAsync",
                 "java/net/URLClassLoader.newInstance", "java/net/Socket.connect" -> true;
            case "java/net/URLClassLoader.<init>", "java/net/Socket.<init>" -> true;
            default -> false;
        };
    }
}
