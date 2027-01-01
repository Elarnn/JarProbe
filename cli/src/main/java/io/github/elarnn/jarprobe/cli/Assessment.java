/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli;

import io.github.elarnn.jarprobe.core.Category;
import io.github.elarnn.jarprobe.core.Finding;
import io.github.elarnn.jarprobe.core.RiskLevel;
import io.github.elarnn.jarprobe.core.Source;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import static io.github.elarnn.jarprobe.cli.ReportSections.evidence;
import static io.github.elarnn.jarprobe.core.Lang.t;

/** Threat summaries and score derived from the underlying findings. */
public record Assessment(Coverage coverage, List<Threat> threats, List<Group> obfuscation, RiskScore score) {
    public enum Coverage { STATIC_ONLY, NO_AGENT, FAILED, PARTIAL, OBSERVED }
    public enum Kind { KNOWN_HASH, FAMILY_PROFILE, STEALER, INFECTED_MOD, MINER, BACKDOOR, SPYWARE, DROPPER, SENSITIVE_ACCESS, DOWNLOADER, SUSPICIOUS_LOADER, EXTERNAL_PROGRAM, PERSISTENCE }
    public enum Pattern { CUSTOM_INDY, DENSE_INDY, NAMES, RUNTIME_NAMES }
    public record Threat(Kind kind, Source source, String reason, String location) {}
    public record Group(Pattern pattern, int count, long classes, RiskLevel highest, List<String> examples) {}
    public record Note(String heading, String body) {}

    static Coverage coverage(ScanReport.Run run, ScanReport.UnverifiedMod unverified) {
        if (run == null || !run.executed()) return Coverage.STATIC_ONLY;
        RunEvidence e = run.observation();
        if (unverified != null || run.timedOut()) return Coverage.PARTIAL;
        if (run.exitCode() != null && run.exitCode() != 0) return Coverage.FAILED;
        if (e == null) return Coverage.PARTIAL;
        if (!e.agentReady() && e.events() == 0) return Coverage.NO_AGENT;
        if (!e.agentReady() || e.targetEvents() == 0 || (run.exitCode() == null && !run.ranOnServer() && (run.client() == null || !run.client().ready()))
                || (run.server() != null && (!run.server().ready() || run.server().fellBack()))) return Coverage.PARTIAL;
        return Coverage.OBSERVED;
    }

    static Assessment of(ScanReport.Run run, ScanReport.UnverifiedMod unverified,
                         List<ScanReport.MethodCorrelation> confirmed, List<Finding> statics, List<Finding> dynamics) {
        Map<Kind, Threat> kinds = new EnumMap<>(Kind.class);
        // Prefer evidence observed by the agent over static indicators of the same kind.
        dynamics.forEach(f -> classify(kinds, f));
        confirmed.forEach(m -> m.dynamicFindings().forEach(f -> classify(kinds, f)));
        confirmed.forEach(m -> m.staticFindings().forEach(f -> classify(kinds, f)));
        statics.forEach(f -> classify(kinds, f));
        List<Group> groups = new ArrayList<>();
        Map<Pattern, List<Finding>> byType = new EnumMap<>(Pattern.class);
        for (Finding f : statics) {
            Pattern p = pattern(f);
            if (p != null) byType.computeIfAbsent(p, ignored -> new ArrayList<>()).add(f);
        }
        byType.forEach((p, list) -> {
            if (list.size() < 3) return;
            List<String> classes = list.stream().map(Finding::className).filter(java.util.Objects::nonNull).distinct().toList();
            groups.add(new Group(p, list.size(), classes.size(), list.stream().map(Finding::risk)
                    .max(RiskLevel::compareTo).orElseThrow(), classes.stream().limit(3).toList()));
        });
        return new Assessment(coverage(run, unverified), List.copyOf(kinds.values()), List.copyOf(groups),
                RiskScore.evaluate(confirmed, statics, dynamics, incomplete(run, unverified)));
    }

    static boolean incomplete(ScanReport.Run run, ScanReport.UnverifiedMod unverified) {
        return unverified != null || (run != null && run.executed() && run.observation() != null
                && coverage(run, unverified) != Coverage.OBSERVED);
    }

    static Pattern pattern(Finding f) {
        if (f.category() != Category.OBFUSCATION || f.risk() == RiskLevel.CRITICAL) return null;
        String indy = evidence(f, "indyCustom=");
        if (indy != null) return "0".equals(indy) ? Pattern.DENSE_INDY : Pattern.CUSTOM_INDY;
        if (evidence(f, "totalNames=") != null) return Pattern.NAMES;
        if (evidence(f, "nameSource=") != null) return Pattern.RUNTIME_NAMES;
        return null;
    }

    public List<Finding> visible(List<Finding> findings) {
        if (obfuscation.isEmpty()) return findings;
        return findings.stream().filter(f -> {
            Pattern p = pattern(f);
            return p == null || obfuscation.stream().noneMatch(g -> g.pattern() == p);
        }).toList();
    }

    private static void classify(Map<Kind, Threat> kinds, Finding f) {
        String hypothesis = evidence(f, "hypothesis=");
        if (hypothesis != null && f.source() == Source.STATIC) {
            switch (hypothesis) {
                case "FAMILY_PROFILE", "KNOWN_HASH", "STEALER", "INFECTED_MOD", "DOWNLOADER", "MINER", "BACKDOOR", "SPYWARE" ->
                        add(kinds, Kind.valueOf(hypothesis), f, f.description());
                default -> { }
            }
        }
        String derived = evidence(f, "derived=");
        String event = evidence(f, "event=");
        String api = evidence(f, "api=");
        if ("WRITE_SCRIPT_EXEC".equals(evidence(f, "chain="))) {
            add(kinds, Kind.DROPPER, f, t("A written file is passed to a script host",
                    "Код передаёт записанный файл интерпретатору скриптов"));
        }
        if ("FOREIGN_PROGRAM_FROM_USER_PLACE".equals(derived)) {
            add(kinds, Kind.EXTERNAL_PROGRAM, f, t("Attempt to run a program from a user directory",
                    "Попытка запуска программы из каталога пользователя"));
        }
        if (f.category() == Category.NETWORK && (evidence(f, "nodes=") != null
                || (evidence(f, "address=") != null && evidence(f, "decode=") != null
                && evidence(f, "request=") != null && f.risk().compareTo(RiskLevel.HIGH) >= 0))) {
            add(kinds, Kind.DOWNLOADER, f, t("Possible next-stage lookup. Download not verified",
                    "Признаки поиска следующей стадии. Загрузка не подтверждена"));
        }
        if ("CLASS_DEFINE".equals(event) || (f.category() == Category.CLASS_LOADING && api != null
                && (api.endsWith(".defineClass") || api.endsWith(".defineHiddenClass")))) {
            add(kinds, Kind.SUSPICIOUS_LOADER, f, t("Defines a class from bytes. Also used by legitimate libraries",
                    "Определение класса из байтов. Встречается и в обычных библиотеках"));
        }
        if (f.source() != Source.DYNAMIC || f.category() != Category.FILE) return;
        String path = evidence(f, "path=");
        if (path == null) return;
        if (("FILE_READ".equals(event) || "FILE_READ_WRITE".equals(event))
                && f.risk().compareTo(RiskLevel.HIGH) >= 0) {
            add(kinds, Kind.SENSITIVE_ACCESS, f, t("Attempt to read a sensitive path. Transmission not verified",
                    "Попытка чтения чувствительного файла. Передача данных не подтверждена"));
        }
        if (("FILE_WRITE".equals(event) || "FILE_READ_WRITE".equals(event)) && RiskTuning.startupPath(path)) {
            add(kinds, Kind.PERSISTENCE, f, t("Write attempt in a startup directory",
                    "Попытка записи в каталог автозагрузки"));
        }
    }

    private static void add(Map<Kind, Threat> map, Kind kind, Finding f, String reason) {
        String where = f.className() == null ? evidence(f, "location=") : f.className()
                + (f.methodName() == null ? "" : "." + f.methodName());
        map.putIfAbsent(kind, new Threat(kind, f.source(), reason, where));
    }

    static String title(Kind kind) {
        return switch (kind) {
            case FAMILY_PROFILE -> t("Static similarity · tentative", "Сходство по коду · гипотеза");
            case KNOWN_HASH -> t("Known file · family or campaign", "Известный файл · семейство или кампания");
            case INFECTED_MOD -> t("Possible injected mod entry point", "Возможное внедрение в мод");
            case STEALER -> t("Possible stealer", "Возможный стилер");
            case MINER -> t("Possible miner", "Возможный майнер");
            case BACKDOOR -> t("Possible backdoor", "Возможный бэкдор");
            case SPYWARE -> t("Possible spyware", "Возможное шпионское ПО");
            case DROPPER -> t("Possible dropper", "Возможный дроппер");
            case SENSITIVE_ACCESS -> t("Sensitive data access", "Доступ к чувствительным данным");
            case DOWNLOADER -> t("Possible downloader", "Возможный загрузчик");
            case SUSPICIOUS_LOADER -> t("Dynamic code loading", "Динамическая загрузка кода");
            case EXTERNAL_PROGRAM -> t("External program", "Внешняя программа");
            case PERSISTENCE -> t("Possible persistence", "Возможное закрепление");
        };
    }

    public List<Note> notes(ScanReport.Run run) {
        List<Note> notes = new ArrayList<>();
        String status = switch (coverage) {
            case STATIC_ONLY -> t("Static only", "Только статика");
            case NO_AGENT -> t("Agent not confirmed", "Подключение агента не подтверждено");
            case FAILED -> t("Run failed", "Ошибка запуска");
            case PARTIAL -> t("Partial", "Частичная проверка");
            case OBSERVED -> t("Target activity observed", "Зафиксирована активность JAR");
        };
        RunEvidence e = run == null ? null : run.observation();
        String details = coverage == Coverage.STATIC_ONLY ? t("No code was run.", "Код не запускался.")
                : t("No telemetry available.", "Нет данных о наблюдении.");
        if (e != null) {
            details = (e.agentReady() ? t("Agent ready", "Агент подключён") : t("No ready signal", "Нет сигнала готовности"))
                    + t(" · Events with JAR frames ", " · Событий с кодом JAR ") + e.targetEvents() + "/" + e.events()
                    + t(" · Child JVMs ", " · Дочерних JVM ") + e.childProcesses()
                    + (e.mainOnStack() ? t(" · main observed", " · main в стеке") : t(" · main not observed", " · main не замечен"))
                    + (run.timedOut() ? t(" · Timed out", " · Таймаут") : "");
        }
        notes.add(new Note(t("Dynamic coverage — ", "Динамический анализ — ") + status, details));
        for (Threat threat : threats) {
            String name = title(threat.kind());
            notes.add(new Note(name + " · " + threat.source(), threat.reason()
                    + (threat.location() == null ? "" : " — " + threat.location())));
        }
        for (Group group : obfuscation) {
            String name = switch (group.pattern()) {
                case CUSTOM_INDY -> t("Custom invokedynamic", "Нестандартный invokedynamic");
                case DENSE_INDY -> t("Dense invokedynamic", "Частый invokedynamic");
                case NAMES -> t("Unusual names", "Необычные имена");
                case RUNTIME_NAMES -> t("Names built at runtime", "Имена, собранные при запуске");
            };
            notes.add(new Note(t("Obfuscation · ", "Обфускация · ") + name + " · " + group.highest(),
                    group.count() + t(" findings across ", " находок · классов ") + group.classes()
                    + t(" · Examples — ", " · Примеры — ") + String.join(", ", group.examples())));
        }
        return notes;
    }
}
