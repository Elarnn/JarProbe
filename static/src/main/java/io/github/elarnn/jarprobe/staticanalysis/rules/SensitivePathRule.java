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
    public record PathPattern(Pattern pattern, String english, String russian) {

        /** A pattern with one description for both languages (the tests and a configured list). */
        public static PathPattern of(String regex, String description) {
            return of(regex, description, description);
        }

        public static PathPattern of(String regex, String english, String russian) {
            return new PathPattern(Pattern.compile(regex, Pattern.CASE_INSENSITIVE), english, russian);
        }

        /** What data lies at such a path, in the current language. */
        public String description() {
            return Lang.t(english, russian);
        }
    }

    public static final List<PathPattern> DEFAULT_PATTERNS = List.of(
            PathPattern.of("(discord(canary|ptb)?|lightcord)[\\\\/]+Local Storage", "the Discord token storage",
                    "хранилище токенов Discord"),
            PathPattern.of("Local Storage[\\\\/]+leveldb", "the LevelDB of a browser or Discord (session tokens)",
                    "LevelDB браузера или Discord (токены сессий)"),
            PathPattern.of("[\\\\/](Login Data|Web Data|Local State)\\b", "Chromium browser data (passwords, the encryption key)",
                    "данные браузера Chromium (пароли, ключ шифрования)"),
            PathPattern.of("Network[\\\\/]+Cookies", "Chromium browser cookies", "куки браузера Chromium"),
            PathPattern.of("\\b(logins\\.json|key4\\.db|cookies\\.sqlite)\\b", "Firefox browser data",
                    "данные браузера Firefox"),
            PathPattern.of("\\b(launcher_accounts(_microsoft_store)?|launcher_profiles|microsoft_accounts|TlauncherProfiles)\\.json",
                    "Minecraft launcher accounts", "аккаунты лаунчера Minecraft"),
            PathPattern.of("(\\.feather|\\.lunarclient|PrismLauncher|MultiMC|PolyMC)[\\\\/].*accounts\\.json",
                    "accounts of a third-party Minecraft launcher", "аккаунты стороннего лаунчера Minecraft"),
            PathPattern.of("\\bwallet\\.dat\\b|Exodus[\\\\/]+exodus\\.wallet|Electrum[\\\\/]+wallets", "a crypto wallet",
                    "криптокошелёк"),
            PathPattern.of("\\.ssh[\\\\/]+id_(rsa|ed25519|ecdsa|dsa)\\b", "an SSH key", "SSH-ключ"),
            PathPattern.of("Telegram Desktop[\\\\/]+tdata\\b|[\\\\/]tdata[\\\\/]key_data", "Telegram sessions", "сессии Telegram"),
            PathPattern.of("\\b(labymod_accounts|minecraftAccounts|accounts_microsoft)\\.json", "launcher sessions", "сессии лаунчеров"),
            PathPattern.of("\\b(seed[ _-]?phrase|mnemonic|recovery[ _-]?phrase|private[ _-]?key)\\.(txt|json|dat)\\b", "wallet secrets", "секреты кошелька"),
            PathPattern.of("config[\\\\/]+loginusers\\.vdf", "Steam sessions", "сессии Steam")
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
        return Lang.t("The string looks like a path to sensitive data: ",
                "Строка похожа на путь к чувствительным данным: ") + pattern.description();
    }
}
