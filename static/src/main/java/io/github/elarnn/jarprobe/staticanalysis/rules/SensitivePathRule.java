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
import java.util.regex.Pattern;

/**
 * Strings that look like paths to sensitive data: Discord tokens, browser data,
 * Minecraft launcher accounts, wallets, keys. The patterns are set by the rule configuration;
 * the scanner opens nothing at these paths - it only compares strings from the bytecode.
 */
public final class SensitivePathRule implements StaticRule {

    /** A regular expression (searched anywhere in the string) and what data lies at such a path. */
    public record PathPattern(Pattern pattern, String description) {

        public static PathPattern of(String regex, String description) {
            return new PathPattern(Pattern.compile(regex, Pattern.CASE_INSENSITIVE), description);
        }
    }

    public static final List<PathPattern> DEFAULT_PATTERNS = List.of(
            PathPattern.of("(discord(canary|ptb)?|lightcord)[\\\\/]+Local Storage", "хранилище токенов Discord"),
            PathPattern.of("Local Storage[\\\\/]+leveldb", "LevelDB браузера или Discord (токены сессий)"),
            PathPattern.of("[\\\\/](Login Data|Web Data|Local State)\\b", "данные браузера Chromium (пароли, ключ шифрования)"),
            PathPattern.of("Network[\\\\/]+Cookies", "куки браузера Chromium"),
            PathPattern.of("\\b(logins\\.json|key4\\.db|cookies\\.sqlite)\\b", "данные браузера Firefox"),
            PathPattern.of("\\b(launcher_accounts(_microsoft_store)?|launcher_profiles|microsoft_accounts|TlauncherProfiles)\\.json",
                    "аккаунты лаунчера Minecraft"),
            PathPattern.of("(\\.feather|\\.lunarclient|PrismLauncher|MultiMC|PolyMC)[\\\\/].*accounts\\.json",
                    "аккаунты стороннего лаунчера Minecraft"),
            PathPattern.of("\\bwallet\\.dat\\b|Exodus[\\\\/]+exodus\\.wallet|Electrum[\\\\/]+wallets", "криптокошелёк"),
            PathPattern.of("\\.ssh[\\\\/]+id_(rsa|ed25519|ecdsa|dsa)\\b", "SSH-ключ"),
            PathPattern.of("config[\\\\/]+loginusers\\.vdf", "сессии Steam")
    );

    private final List<PathPattern> patterns;

    public SensitivePathRule() {
        this(DEFAULT_PATTERNS);
    }

    public SensitivePathRule(List<PathPattern> patterns) {
        this.patterns = List.copyOf(patterns);
    }

    @Override
    public List<Finding> checkClass(ClassEntry entry) {
        List<Finding> findings = new ArrayList<>();
        for (StringConstant constant : ClassStrings.of(entry.classNode())) {
            PathPattern match = match(constant.value());
            if (match != null) {
                List<String> evidence = new ArrayList<>();
                evidence.add("string=" + constant.value());
                evidence.add("pattern=" + match.pattern().pattern());
                if (constant.insn() != null) {
                    Findings.addLine(evidence, constant.insn());
                }
                findings.add(Findings.inClass(Category.FILE, RiskLevel.HIGH, entry, constant.method(),
                        description(match), evidence));
            }
        }
        return findings;
    }

    @Override
    public List<Finding> checkBrokenClass(BrokenClassEntry entry) {
        List<Finding> findings = new ArrayList<>();
        for (String value : entry.pool().strings()) {
            PathPattern match = match(value);
            if (match != null) {
                findings.add(Findings.inBrokenClass(Category.FILE, RiskLevel.HIGH, entry, description(match),
                        List.of("string=" + value, "pattern=" + match.pattern().pattern())));
            }
        }
        return findings;
    }

    /** The first pattern the string matches, or null if the string looks like an ordinary path. */
    private PathPattern match(String value) {
        for (PathPattern pattern : patterns) {
            if (pattern.pattern().matcher(value).find()) {
                return pattern;
            }
        }
        return null;
    }

    private static String description(PathPattern pattern) {
        return "Строка похожа на путь к чувствительным данным: " + pattern.description();
    }
}
