package io.github.elarnn.jarprobe.gui;

import io.github.elarnn.jarprobe.cli.ReportSections;
import io.github.elarnn.jarprobe.cli.ScanReport;
import io.github.elarnn.jarprobe.cli.Verdict;
import io.github.elarnn.jarprobe.core.Category;
import io.github.elarnn.jarprobe.core.Finding;
import io.github.elarnn.jarprobe.core.RiskLevel;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Locale;

/** Labels and formatting for the window: presentation only, no scanning logic. */
final class Format {

    private static final Locale RU = Locale.forLanguageTag("ru");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss.SSS");

    private Format() {
    }

    static String fileSize(long bytes) {
        if (bytes < 1024) {
            return bytes + " Б";
        }
        if (bytes < 1024 * 1024) {
            return String.format(RU, "%.1f КБ", bytes / 1024.0);
        }
        return String.format(RU, "%.1f МБ", bytes / (1024.0 * 1024));
    }

    static String duration(long millis) {
        if (millis < 60_000) {
            return String.format(RU, "%.1f с", millis / 1000.0);
        }
        long seconds = millis / 1000;
        return seconds / 60 + " мин " + seconds % 60 + " с";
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
            case CRITICAL -> "Критический";
            case HIGH -> "Высокий";
            case MEDIUM -> "Средний";
            case LOW -> "Низкий";
            case INFO -> "Инфо";
        };
    }

    /** CSS class of the risk level color: risk-critical, risk-high, ... */
    static String riskClass(RiskLevel risk) {
        return "risk-" + risk.name().toLowerCase(Locale.ROOT);
    }

    static String categoryLabel(Category category) {
        return switch (category) {
            case NETWORK -> "Сеть";
            case FILE -> "Файлы";
            case PROCESS -> "Процессы";
            case CLASS_LOADING -> "Загрузка классов";
            case REFLECTION -> "Рефлексия";
            case OBFUSCATION -> "Обфускация";
            case ANALYSIS_EVASION -> "Уклонение от анализа";
            case METADATA -> "Метаданные";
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
            out.append("  ·  строка ").append(line);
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
            case "timeShift" -> "вынужденный: сдвиг времени";
            case "forced" -> "вынужденный: принудительный вызов";
            default -> "вынужденный: " + trigger;
        };
    }

    static String runSummary(ScanReport.Run run) {
        if (!run.executed()) {
            return "Не запускался — " + run.skippedReason();
        }
        String time = duration(run.durationMillis());
        if (run.timedOut()) {
            return "Прерван по таймауту через " + time;
        }
        if (run.exitCode() == null) {
            // Only the server run ends this way: JarProbe itself stopped the server once it was ready.
            return "Сервер остановлен после готовности через " + time;
        }
        return "Завершился с кодом " + run.exitCode() + " за " + time;
    }
}
