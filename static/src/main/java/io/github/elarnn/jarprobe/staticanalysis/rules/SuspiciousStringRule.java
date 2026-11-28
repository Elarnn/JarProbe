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
import io.github.elarnn.jarprobe.staticanalysis.BrokenClassEntry;
import io.github.elarnn.jarprobe.staticanalysis.ClassEntry;
import io.github.elarnn.jarprobe.staticanalysis.ClassStrings;
import io.github.elarnn.jarprobe.staticanalysis.ClassStrings.StringConstant;
import io.github.elarnn.jarprobe.staticanalysis.Findings;
import io.github.elarnn.jarprobe.staticanalysis.StaticRule;
import io.github.elarnn.jarprobe.staticanalysis.rules.DeadDropHosts.HostPattern;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * URLs in string constants. A Discord webhook and an address from which the next stage is usually
 * taken (DeadDropHosts) are told apart from an ordinary link and get a high risk.
 */
public final class SuspiciousStringRule implements StaticRule {

    // A prefix is enough: the id and token are often substituted by concatenation.
    private static final Pattern DISCORD_WEBHOOK = Pattern.compile(
            "(?i)(?:ptb\\.|canary\\.)?discord(?:app)?\\.com/api/(?:v\\d+/)?webhooks");
    private static final Pattern URL = Pattern.compile("(?i)\\b(?:https?|ftp|wss?)://[^\\s\"'<>]+");

    /** What a string turned out to be; the same verdict for an intact class and for a broken one. */
    private record Hit(RiskLevel risk, String description) {
    }

    private final List<HostPattern> deadDropHosts;

    public SuspiciousStringRule() {
        this(DeadDropHosts.DEFAULT);
    }

    /** @param deadDropHosts addresses of the next stage; the tests pass fake ones here */
    public SuspiciousStringRule(List<HostPattern> deadDropHosts) {
        this.deadDropHosts = List.copyOf(deadDropHosts);
    }

    @Override
    public List<Finding> checkClass(ClassEntry entry) {
        List<Finding> findings = new ArrayList<>();
        for (StringConstant constant : ClassStrings.of(entry.classNode())) {
            Hit hit = hit(constant.value());
            if (hit != null) {
                List<String> evidence = new ArrayList<>();
                evidence.add("string=" + constant.value());
                if (constant.insn() != null) {
                    Findings.addLine(evidence, constant.insn());
                }
                findings.add(Findings.inClass(Category.NETWORK, hit.risk(), entry, constant.method(),
                        hit.description(), evidence));
            }
        }
        return findings;
    }

    @Override
    public List<Finding> checkBrokenClass(BrokenClassEntry entry) {
        List<Finding> findings = new ArrayList<>();
        for (String value : entry.pool().strings()) {
            Hit hit = hit(value);
            if (hit != null) {
                findings.add(Findings.inBrokenClass(Category.NETWORK, hit.risk(), entry, hit.description(),
                        List.of("string=" + value)));
            }
        }
        return findings;
    }

    private Hit hit(String value) {
        if (DISCORD_WEBHOOK.matcher(value).find()) {
            return new Hit(RiskLevel.HIGH, Lang.t("A Discord webhook in the code - a common channel for sending stolen data",
                    "Discord webhook в коде — частый канал отправки украденных данных"));
        }
        Matcher url = URL.matcher(value);
        if (!url.find()) {
            return null;
        }
        String address = url.group();
        // Only a whole URL: a bare host is indistinguishable from a package name in a string.
        HostPattern deadDrop = DeadDropHosts.inUrl(address, deadDropHosts);
        if (deadDrop != null) {
            return new Hit(deadDrop.riskOf(address), Lang.t("An address the next stage is usually taken from (",
                    "Адрес, откуда обычно берут следующую стадию (") + deadDrop.description() + "): " + address);
        }
        return new Hit(RiskLevel.LOW, Lang.t("A URL in the code: ", "URL в коде: ") + address);
    }
}
