package io.github.elarnn.jarprobe.staticanalysis.rules;

import io.github.elarnn.jarprobe.core.Category;
import io.github.elarnn.jarprobe.core.Finding;
import io.github.elarnn.jarprobe.core.RiskLevel;
import io.github.elarnn.jarprobe.staticanalysis.BrokenClassEntry;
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

    /** What a string turned out to be; the same verdict for an intact class and for a broken one. */
    private record Hit(RiskLevel risk, String description) {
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

    private static Hit hit(String value) {
        if (DISCORD_WEBHOOK.matcher(value).find()) {
            return new Hit(RiskLevel.HIGH, "Discord webhook в коде — частый канал отправки украденных данных");
        }
        Matcher url = URL.matcher(value);
        return url.find() ? new Hit(RiskLevel.LOW, "URL в коде: " + url.group()) : null;
    }
}
