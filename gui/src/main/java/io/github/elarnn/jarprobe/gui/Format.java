/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.gui;

import io.github.elarnn.jarprobe.cli.ReportSections;
import io.github.elarnn.jarprobe.cli.ScanReport;
import io.github.elarnn.jarprobe.cli.Verdict;
import io.github.elarnn.jarprobe.core.Category;
import io.github.elarnn.jarprobe.core.Finding;
import io.github.elarnn.jarprobe.core.Lang;
import io.github.elarnn.jarprobe.core.RiskLevel;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Locale;

/** Labels and formatting for the window: presentation only, no scanning logic. */
final class Format {

    private static final Locale RU = Locale.forLanguageTag("ru");
    /** Russian numbers have a decimal comma, English ones a point. */
    private static Locale numbers() {
        return Lang.russian() ? RU : Locale.ROOT;
    }

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss.SSS");

    private Format() {
    }

    static String fileSize(long bytes) {
        if (bytes < 1024) {
            return bytes + Lang.t(" B", " Б");
        }
        if (bytes < 1024 * 1024) {
            return String.format(numbers(), "%.1f", bytes / 1024.0) + Lang.t(" KB", " КБ");
        }
        return String.format(numbers(), "%.1f", bytes / (1024.0 * 1024)) + Lang.t(" MB", " МБ");
    }

    static String duration(long millis) {
        if (millis < 60_000) {
            return String.format(numbers(), "%.1f", millis / 1000.0) + Lang.t(" s", " с");
        }
        long seconds = millis / 1000;
        return seconds / 60 + Lang.t(" min ", " мин ") + seconds % 60 + Lang.t(" s", " с");
    }

    /** The instant from evidence time= in the time zone zone; an unparsed string is returned as is. */
    static String time(String isoInstant, ZoneId zone) {
        try {
            return TIME.format(Instant.parse(isoInstant).atZone(zone));
        } catch (DateTimeParseException e) {
            return ReportSections.shortTime(isoInstant);
        }
    }

    static String riskLabel(RiskLevel risk) {
        return switch (risk) {
            case CRITICAL -> Lang.t("Critical", "Критический");
            case HIGH -> Lang.t("High", "Высокий");
            case MEDIUM -> Lang.t("Medium", "Средний");
            case LOW -> Lang.t("Low", "Низкий");
            case INFO -> Lang.t("Info", "Инфо");
        };
    }

    /** CSS class of the risk level color: risk-critical, risk-high, ... */
    static String riskClass(RiskLevel risk) {
        return "risk-" + risk.name().toLowerCase(Locale.ROOT);
    }

    static String categoryLabel(Category category) {
        return switch (category) {
            case NETWORK -> Lang.t("Network", "Сеть");
            case FILE -> Lang.t("Files", "Файлы");
            case PROCESS -> Lang.t("Processes", "Процессы");
            case CLASS_LOADING -> Lang.t("Class loading", "Загрузка классов");
            case REFLECTION -> Lang.t("Reflection", "Рефлексия");
            case OBFUSCATION -> Lang.t("Obfuscation", "Обфускация");
            case ANALYSIS_EVASION -> Lang.t("Analysis evasion", "Уклонение от анализа");
            case METADATA -> Lang.t("Metadata", "Метаданные");
        };
    }

    static Icon categoryIcon(Category category) {
        return switch (category) {
            case NETWORK -> Icon.GLOBE;
            case FILE -> Icon.FILE_TEXT;
            case PROCESS -> Icon.TERMINAL;
            case CLASS_LOADING -> Icon.LAYERS;
            case REFLECTION -> Icon.CODE;
            case OBFUSCATION -> Icon.HASH;
            case ANALYSIS_EVASION -> Icon.EYE_OFF;
            case METADATA -> Icon.TAG;
        };
    }

    static Icon verdictIcon(Verdict verdict) {
        return switch (verdict) {
            case CLEAN -> Icon.SHIELD_CHECK;
            case REVIEW -> Icon.SHIELD_QUESTION;
            case SUSPICIOUS -> Icon.SHIELD_ALERT;
            case DANGEROUS -> Icon.SHIELD_X;
        };
    }

    /** CSS class of the verdict: verdict-clean, verdict-dangerous, ... */
    static String verdictClass(Verdict verdict) {
        return "verdict-" + verdict.name().toLowerCase(Locale.ROOT);
    }

    /** Where in the code: class.method and line; null if the class is unknown. */
    static String location(Finding finding) {
        if (finding.className() == null) {
            return null;
        }
        StringBuilder out = new StringBuilder(finding.className());
        if (finding.methodName() != null) {
            out.append('.').append(finding.methodName());
        }
        String line = ReportSections.evidence(finding, "line=");
        if (line != null) {
            out.append(Lang.t("  ·  line ", "  ·  строка ")).append(line);
        }
        return out.toString();
    }

    /** Label of forced execution (stage 8); null - natural behavior. */
    static String triggerLabel(Finding finding) {
        String trigger = ReportSections.evidence(finding, "trigger=");
        if (trigger == null) {
            return null;
        }
        return switch (trigger) {
            case "timeShift" -> Lang.t("forced: time shift", "вынужденный: сдвиг времени");
            case "forced" -> Lang.t("forced: forced call", "вынужденный: принудительный вызов");
            default -> Lang.t("forced: ", "вынужденный: ") + trigger;
        };
    }

    static String runSummary(ScanReport.Run run) {
        if (!run.executed()) {
            return Lang.t("Not run - ", "Не запускался — ") + run.skippedReason();
        }
        String time = duration(run.durationMillis());
        if (run.client() != null && run.client().ready())
            return Lang.t("Client stopped after startup · ", "Клиент остановлен после запуска · ") + time;
        if (run.timedOut()) {
            return Lang.t("Stopped by the timeout after ", "Прерван по таймауту через ") + time;
        }
        if (run.exitCode() == null) {
            // Only the server run ends this way: JarProbe itself stopped the server once it was ready.
            return Lang.t("The server was stopped after getting ready, after ", "Сервер остановлен после готовности через ") + time;
        }
        return Lang.t("Exited with code " + run.exitCode() + " after ", "Завершился с кодом " + run.exitCode() + " за ") + time;
    }
}
