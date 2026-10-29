package io.github.elarnn.jarprobe.staticanalysis.rules;

import io.github.elarnn.jarprobe.core.Category;
import io.github.elarnn.jarprobe.core.Finding;
import io.github.elarnn.jarprobe.core.RiskLevel;
import io.github.elarnn.jarprobe.staticanalysis.ClassEntry;
import io.github.elarnn.jarprobe.staticanalysis.ClassStrings;
import io.github.elarnn.jarprobe.staticanalysis.ClassStrings.StringConstant;
import io.github.elarnn.jarprobe.staticanalysis.Findings;
import io.github.elarnn.jarprobe.staticanalysis.StaticRule;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** URLs in string constants; Discord webhooks - separately and with high risk. */
public final class SuspiciousStringRule implements StaticRule {

    // A prefix is enough: the id and token are often substituted by concatenation.
    private static final Pattern DISCORD_WEBHOOK = Pattern.compile(
            "(?i)(?:ptb\\.|canary\\.)?discord(?:app)?\\.com/api/(?:v\\d+/)?webhooks");
    private static final Pattern URL = Pattern.compile("(?i)\\b(?:https?|ftp|wss?)://[^\\s\"'<>]+");

    @Override
    public List<Finding> checkClass(ClassEntry entry) {
        List<Finding> findings = new ArrayList<>();
        for (StringConstant constant : ClassStrings.of(entry.classNode())) {
            if (DISCORD_WEBHOOK.matcher(constant.value()).find()) {
                findings.add(finding(entry, constant, RiskLevel.HIGH,
                        "Discord webhook в коде — частый канал отправки украденных данных"));
                continue;
            }
            Matcher url = URL.matcher(constant.value());
            if (url.find()) {
                findings.add(finding(entry, constant, RiskLevel.LOW, "URL в коде: " + url.group()));
            }
        }
        return findings;
    }

    private static Finding finding(ClassEntry entry, StringConstant constant, RiskLevel risk, String description) {
        List<String> evidence = new ArrayList<>();
        evidence.add("string=" + constant.value());
        if (constant.insn() != null) {
            Findings.addLine(evidence, constant.insn());
        }
        return Findings.inClass(Category.NETWORK, risk, entry, constant.method(), description, evidence);
    }
}
