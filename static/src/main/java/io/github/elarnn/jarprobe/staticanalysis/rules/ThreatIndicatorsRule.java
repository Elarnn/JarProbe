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
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Compound indicators are hypotheses. No inference of a successful transfer or execution. */
public final class ThreatIndicatorsRule implements StaticRule {
    @Override
    public List<Finding> checkClass(ClassEntry entry) {
        List<Finding> findings = new ArrayList<>();
        for (MethodNode method : entry.classNode().methods) {
            boolean pool = false, protocol = false, capture = false, post = false, send = false;
            boolean process = false, processInput = false, processOutput = false, socketInput = false, socketOutput = false;
            boolean webhook = false, read = false;
            for (var insn : method.instructions) {
                if (insn instanceof LdcInsnNode ldc && ldc.cst instanceof String text) {
                    String value = text.toLowerCase(Locale.ROOT);
                    pool |= value.startsWith("stratum+tcp://") || value.startsWith("stratum+ssl://");
                    protocol |= value.contains("mining.subscribe") || value.contains("mining.authorize");
                    webhook |= value.contains("discord.com/api/webhooks/") || value.contains("discordapp.com/api/webhooks/");
                }
                if (!(insn instanceof MethodInsnNode call)) continue;
                switch (call.owner + "." + call.name) {
                    case "java/awt/Robot.createScreenCapture", "java/awt/Robot.createMultiResolutionScreenCapture" -> capture = true;
                    case "java/net/http/HttpRequest$Builder.POST" -> post = true;
                    case "java/net/http/HttpClient.send", "java/net/http/HttpClient.sendAsync" -> send = true;
                    case "java/lang/Runtime.exec", "java/lang/ProcessBuilder.start" -> process = true;
                    case "java/lang/Process.getInputStream" -> processInput = true;
                    case "java/lang/Process.getOutputStream" -> processOutput = true;
                    case "java/net/Socket.getInputStream" -> socketInput = true;
                    case "java/net/Socket.getOutputStream" -> socketOutput = true;
                    case "java/nio/file/Files.readAllBytes", "java/nio/file/Files.readString",
                         "java/nio/file/Files.readAllLines" -> read = true;
                    default -> { }
                }
            }
            if (pool && protocol) {
                findings.add(indicator(entry, method, "MINER", "stratum+mining-rpc",
                        "Stratum pool and mining protocol messages in one method",
                        "В одном методе есть адрес пула Stratum и сообщения протокола майнинга"));
            }
            if (process && processInput && processOutput && socketInput && socketOutput) {
                findings.add(indicator(entry, method, "BACKDOOR", "process-io+socket-io",
                        "One method starts a process and accesses both directions of process and socket I/O",
                        "Один метод запускает процесс и открывает потоки ввода и вывода процесса и сокета"));
            }
            if (capture && post && send) {
                findings.add(indicator(entry, method, "SPYWARE", "screen-capture+http-post",
                        "Screen capture and HTTP POST in one method. Transfer of the image is unverified",
                        "Снимок экрана и HTTP POST в одном методе. Передача снимка не подтверждена"));
            }
            if (webhook && read && post && send) {
                for (var insn : method.instructions) {
                    if (insn instanceof LdcInsnNode ldc && ldc.cst instanceof String text
                            && SensitivePathRule.DEFAULT_PATTERNS.stream().anyMatch(p -> p.pattern().matcher(text).find())) {
                        findings.add(indicator(entry, method, "STEALER", "sensitive-path+read+webhook+http-post",
                                "Sensitive path, file read and webhook POST indicators together. Transfer unverified",
                                "В методе есть чувствительный путь, чтение файла, вебхук и POST. Передача не подтверждена"));
                        break;
                    }
                }
            }
        }
        return findings;
    }

    private static Finding indicator(ClassEntry entry, MethodNode method, String kind, String indicators,
                                     String english, String russian) {
        return Findings.inClass(Category.NETWORK, RiskLevel.HIGH, entry, method, Lang.t(english, russian),
                List.of("hypothesis=" + kind, "indicators=" + indicators));
    }
}
