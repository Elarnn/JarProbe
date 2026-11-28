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
import io.github.elarnn.jarprobe.core.Source;
import io.github.elarnn.jarprobe.staticanalysis.BrokenClassEntry;
import io.github.elarnn.jarprobe.staticanalysis.ClassEntry;
import io.github.elarnn.jarprobe.staticanalysis.ClassStrings;
import io.github.elarnn.jarprobe.staticanalysis.ClassStrings.StringConstant;
import io.github.elarnn.jarprobe.staticanalysis.StaticRule;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * A dead-drop through a blockchain: the address of the next stage is written into a contract, and the jar
 * reads it with an eth_call through public RPC nodes. One such node is a legitimate wallet; a list of
 * interchangeable nodes plus a JSON-RPC call is a channel that cannot be taken down by blocking a domain.
 * The count is kept over the whole jar: the nodes usually lie in one class and the call in another.
 */
public final class BlockchainDropRule implements StaticRule {

    /** Fewer nodes than this is an ordinary integration, not a reserve of interchangeable drops. */
    static final int MIN_NODES = 3;
    private static final int MAX_LISTED = 8;

    private static final List<Pattern> RPC_HOSTS = List.of(
            Pattern.compile("(?i)(^|\\.)(infura|alchemy|ankr|quicknode|llamarpc|publicnode|blockpi|drpc|chainstack"
                    + "|nodereal|blastapi|omniatech|tenderly|flashbots|mevblocker|etherscan)\\."),
            Pattern.compile("(?i)(^|\\.|-)(eth|rpc|mainnet|web3)(\\.|-)"));
    private static final Pattern JSON_RPC_METHOD = Pattern.compile("^eth_[a-zA-Z]+$");
    private static final Pattern URL = Pattern.compile("(?i)\\b(?:https?|wss?)://[^\\s\"'<>]+");
    private static final Pattern HOST = Pattern.compile("(?i)^[a-z][a-z0-9+.-]*://(?:[^/@\\s]*@)?([^/:?#\\s]+)");

    private final Set<String> nodes = new LinkedHashSet<>();
    private final Set<String> methods = new LinkedHashSet<>();
    private String firstLocation;

    @Override
    public List<Finding> checkClass(ClassEntry entry) {
        for (StringConstant constant : ClassStrings.of(entry.classNode())) {
            collect(constant.value(), entry.location());
        }
        return List.of();
    }

    @Override
    public List<Finding> checkBrokenClass(BrokenClassEntry entry) {
        for (String value : entry.pool().strings()) {
            collect(value, entry.location());
        }
        return List.of();
    }

    /** Everything collected over the scan; after it the rule is ready for the next jar. */
    @Override
    public List<Finding> finish() {
        List<Finding> findings = new ArrayList<>();
        if (nodes.size() >= MIN_NODES && !methods.isEmpty()) {
            List<String> evidence = new ArrayList<>();
            evidence.add("nodes=" + nodes.size());
            nodes.stream().limit(MAX_LISTED).forEach(node -> evidence.add("node=" + node));
            evidence.add("methods=" + String.join(" ", methods));
            if (firstLocation != null) {
                evidence.add("location=" + firstLocation);
            }
            findings.add(new Finding(Source.STATIC, Category.NETWORK, RiskLevel.HIGH, null, null,
                    Lang.t("Interchangeable public Ethereum RPC nodes (" + nodes.size() + ") and calls to "
                                    + String.join(", ", methods) + " - the address of the next stage is read from "
                                    + "the blockchain, such a channel cannot be cut off by blocking a domain",
                            "Взаимозаменяемые публичные RPC-узлы Ethereum (" + nodes.size() + ") и вызовы "
                                    + String.join(", ", methods) + " — адрес следующей стадии читают из блокчейна, "
                                    + "такой канал не отключить блокировкой домена"), evidence));
        }
        nodes.clear();
        methods.clear();
        firstLocation = null;
        return findings;
    }

    private void collect(String value, String location) {
        if (JSON_RPC_METHOD.matcher(value).matches()) {
            methods.add(value);
            remember(location);
            return;
        }
        var url = URL.matcher(value);
        if (!url.find()) {
            return;
        }
        var host = HOST.matcher(url.group());
        if (!host.find()) {
            return;
        }
        String name = host.group(1);
        if (RPC_HOSTS.stream().anyMatch(pattern -> pattern.matcher(name).find())) {
            nodes.add(name);
            remember(location);
        }
    }

    private void remember(String location) {
        if (firstLocation == null) {
            firstLocation = location;
        }
    }
}
