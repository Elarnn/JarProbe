/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli;

import io.github.elarnn.jarprobe.core.Finding;
import io.github.elarnn.jarprobe.core.Lang;
import io.github.elarnn.jarprobe.core.RiskLevel;

import java.util.List;
import java.util.Map;

/**
 * Final scan report: the same object is printed as text and saved as JSON.
 *
 * @param confirmed   methods where static analysis found suspicious code and the run showed behavior in them
 * @param staticOnly  static findings that did not show up in the run or do not belong to a method
 * @param dynamicOnly behavior during the run that is not linked to any static finding
 * @param metadata    mod information (fabric.mod.json, mods.toml)
 * @param totals      number of all findings by original risk level, without those taken out into serverActivity
 * @param unverified  non-null if the jar is a mod or plugin without Main-Class: running it via java -jar did not execute its code
 * @param libraries   quiet findings from library packages, collapsed into groups with a counter
 * @param bloat       non-null if the jar consists mostly of foreign library classes
 * @param serverActivity non-null if the server run took out what the server did by itself: it is counted here and is
 *                    not part of the lists above or of the verdict
 */
public record ScanReport(
        Target target,
        Verdict verdict,
        List<String> reasons,
        Run run,
        List<MethodCorrelation> confirmed,
        List<Finding> staticOnly,
        List<Finding> dynamicOnly,
        List<Finding> metadata,
        Map<RiskLevel, Long> totals,
        UnverifiedMod unverified,
        List<LibraryGroup> libraries,
        Bloat bloat,
        ServerActivity serverActivity,
        Assessment assessment) {

    public ScanReport(Target target, Verdict verdict, List<String> reasons, Run run,
                      List<MethodCorrelation> confirmed, List<Finding> staticOnly, List<Finding> dynamicOnly,
                      List<Finding> metadata, Map<RiskLevel, Long> totals, UnverifiedMod unverified,
                      List<LibraryGroup> libraries, Bloat bloat, ServerActivity serverActivity) {
        this(target, verdict, reasons, run, confirmed, staticOnly, dynamicOnly, metadata, totals, unverified,
                libraries, bloat, serverActivity, Assessment.of(run, unverified, confirmed, staticOnly, dynamicOnly));
    }

    /** Without the summary of the server's own activity: a run through java -jar and the tests that build a report by hand. */
    public ScanReport(Target target, Verdict verdict, List<String> reasons, Run run,
                      List<MethodCorrelation> confirmed, List<Finding> staticOnly, List<Finding> dynamicOnly,
                      List<Finding> metadata, Map<RiskLevel, Long> totals, UnverifiedMod unverified,
                      List<LibraryGroup> libraries, Bloat bloat) {
        this(target, verdict, reasons, run, confirmed, staticOnly, dynamicOnly, metadata, totals, unverified,
                libraries, bloat, null);
    }

    /** The short form: a report without the sections of stage 16 (the tests build it by hand). */
    public ScanReport(Target target, Verdict verdict, List<String> reasons, Run run,
                      List<MethodCorrelation> confirmed, List<Finding> staticOnly, List<Finding> dynamicOnly,
                      List<Finding> metadata, Map<RiskLevel, Long> totals, UnverifiedMod unverified) {
        this(target, verdict, reasons, run, confirmed, staticOnly, dynamicOnly, metadata, totals, unverified,
                List.of(), null, null);
    }

    @com.fasterxml.jackson.annotation.JsonProperty("identification")
    public Identification identification() { return Identification.of(this); }

    /** The run folder is deleted: the report must not point at it. */
    ScanReport withoutRunFolder() {
        return new ScanReport(target, verdict, reasons, run.withoutFolder(), confirmed, staticOnly, dynamicOnly, metadata,
                totals, unverified, libraries, bloat, serverActivity, assessment);
    }

    public record Target(String path, long sizeBytes, String sha256) {
    }

    /**
     * The run verified nothing: the mod has no java -jar entry point, only the loader calls its code.
     *
     * @param modKind what kind of mod: «Fabric», «Forge», «NeoForge» or «plugin (plugin.yml)»
     * @param reason  why the run did not work
     * @param advice  how to check the mod
     * @param title   the heading of the notice
     */
    public record UnverifiedMod(String modKind, String reason, String advice, String title) {

        public static String modTitle() {
            return Lang.t("The run verified nothing: this is a mod, not an application",
                    "Запуск ничего не проверил: это мод, а не приложение");
        }

        public static String serverTitle() {
            return Lang.t("The run verified nothing: the server did not get ready",
                    "Запуск ничего не проверил: сервер не дошёл до готовности");
        }

        public static String notLoadedTitle() {
            return Lang.t("The run verified nothing: the server did not load the mod",
                    "Запуск ничего не проверил: сервер не загрузил мод");
        }

        public UnverifiedMod(String modKind, String reason, String advice) {
            this(modKind, reason, advice, modTitle());
        }

        /** The jar was started, but nothing confirms that the agent watched it. */
        static UnverifiedMod notObserved() {
            return new UnverifiedMod("JAR",
                    Lang.t("Agent startup or log could not be verified.", "Нет подтверждения запуска агента или журнала."),
                    Lang.t("Do not treat this as a clean run.", "Отсутствие событий не подтверждает безопасность."),
                    Lang.t("Incomplete observation", "Неполное наблюдение"));
        }

        /** The mod was put into its loader's server, but the server never got ready, so the mod may not have loaded. */
        public static UnverifiedMod serverNotReady(String loader) {
            return new UnverifiedMod(loader,
                    Lang.t("The " + loader + " server did not get ready in the given time or crashed on start: the mod "
                                    + "may never have loaded, and the absence of behavior proves nothing.",
                            "Сервер " + loader + " не дошёл до готовности за отведённое время или упал при запуске: "
                                    + "мод мог так и не загрузиться, и отсутствие поведения ничего не доказывает."),
                    Lang.t("Open output.log in the run folder: it shows where the server stopped. If it ran out of "
                                    + "time, increase the timeout.",
                            "Откройте output.log в папке запуска: там видно, на чём остановился сервер. Если ему не "
                                    + "хватило времени, увеличьте таймаут."),
                    serverTitle());
        }

        /** The server got ready, but its log does not list the mod: the loader did not start its code. */
        public static UnverifiedMod notLoaded(String loader, String modId) {
            return new UnverifiedMod(loader,
                    Lang.t("The " + loader + " server started, but its log does not list the mod \"" + modId + "\": "
                                    + "the loader did not load it (for example, the mod is client-only or lacks "
                                    + "dependencies). The mod code did not run, and the absence of behavior proves nothing.",
                            "Сервер " + loader + " запустился, но в его журнале нет мода «" + modId + "»: загрузчик не "
                                    + "подключил его (например, мод только для клиента или ему не хватает зависимостей). "
                                    + "Код мода не выполнялся, и отсутствие поведения ничего не доказывает."),
                    Lang.t("Open latest.log in the run folder and find the mod in the list of loaded ones; in the report "
                                    + "metadata see environment and depends. Check such a mod with java -jar or in a client "
                                    + "on a test machine.",
                            "Откройте latest.log в папке запуска и найдите мод в списке загруженных; в метаданных отчёта "
                                    + "смотрите environment и depends. Проверяйте такой мод запуском java -jar или в "
                                    + "клиенте на тестовой машине."),
                    notLoadedTitle());
        }

        public static UnverifiedMod of(String modKind) {
            return new UnverifiedMod(modKind,
                    Lang.t("The mod (" + modKind + ") has no Main-Class: java -jar does not start it, only its "
                                    + "loader calls the mod code, so nothing ran during the run.",
                            "Мод (" + modKind + ") не имеет Main-Class: команда java -jar его не запускает, "
                                    + "код мода вызывает только его загрузчик, поэтому при запуске ничего не выполнилось."),
                    Lang.t("The result rests on static analysis only. To see what the mod does, run it inside its loader "
                                    + "on a test server in a virtual machine.",
                            "Результат опирается только на статический анализ. Чтобы увидеть поведение мода, запустите "
                                    + "его внутри загрузчика на тестовом сервере в виртуальной машине."));
        }
    }

    /** Reaching a texture atlas is evidence of client startup, not proof that the mod executed. */
    public record ClientMode(String minecraft, String loaderVersion, boolean ready, String console) {
        public String summary() {
            return "Minecraft " + minecraft + " · Fabric " + loaderVersion + Lang.t(" · client", " · клиент")
                    + (ready ? Lang.t(" · texture atlas created", " · атлас текстур создан")
                             : Lang.t(" · startup not confirmed", " · запуск не подтверждён"));
        }
    }

    /**
     * @param executed whether the jar was run; if not, the reason is in skippedReason
     * @param exitCode exit code; null if there was no run or it was interrupted by the timeout
     * @param workDir  run folder: agent events, program output, class dumps
     * @param vmHidden the program read a system property that gives away a virtual machine and got an ordinary value
     *                 instead, so the environment it observed was changed
     * @param server   non-null if the run through a loader server was requested (stage 17): how it went
     */
    public record Run(boolean executed, String skippedReason, Integer exitCode, boolean timedOut,
                      long durationMillis, String workDir, boolean vmHidden, ServerMode server,
                      RunEvidence observation, boolean sandbox, ClientMode client) {
        public Run(boolean executed, String skippedReason, Integer exitCode, boolean timedOut,
                   long durationMillis, String workDir, boolean vmHidden, ServerMode server,
                   RunEvidence observation, boolean sandbox) {
            this(executed, skippedReason, exitCode, timedOut, durationMillis, workDir, vmHidden, server,
                    observation, sandbox, null);
        }


        public Run(boolean executed, String skippedReason, Integer exitCode, boolean timedOut,
                   long durationMillis, String workDir, boolean vmHidden, ServerMode server, RunEvidence observation) {
            this(executed, skippedReason, exitCode, timedOut, durationMillis, workDir, vmHidden, server, observation, false);
        }

        Run inSandbox() {
            return new Run(executed, skippedReason, exitCode, timedOut, durationMillis, null, vmHidden, server, observation, true, client);
        }

        Run withoutFolder() {
            return new Run(executed, skippedReason, exitCode, timedOut, durationMillis, null, vmHidden, server, observation, sandbox, client);
        }

        public String sandboxNote() {
            return Lang.t("Bubblewrap · Linux · network disabled · no local fallback",
                    "Песочница Bubblewrap · Linux · без сети и без перехода к локальному запуску");
        }

        public Run(boolean executed, String skippedReason, Integer exitCode, boolean timedOut,
                   long durationMillis, String workDir, boolean vmHidden, ServerMode server) {
            this(executed, skippedReason, exitCode, timedOut, durationMillis, workDir, vmHidden, server, null);
        }

        Run observed(RunEvidence evidence) {
            return observed(evidence, vmHidden);
        }

        Run observed(RunEvidence evidence, boolean vmHidden) {
            return new Run(executed, skippedReason, exitCode, timedOut, durationMillis, workDir, vmHidden, server, evidence, sandbox, client);
        }

        public static String vmHiddenTitle() {
            return Lang.t("Virtual machine markers replaced", "Признаки виртуальной машины подменены");
        }

        public static String vmHiddenNote() {
            return Lang.t("The program read system properties that give away a virtual machine, and the agent "
                            + "returned ordinary values. Other signs of a virtual machine were not hidden, so the "
                            + "program may still have behaved differently than on an ordinary machine.",
                    "Программа прочитала системные свойства, которые выдают виртуальную машину, и агент вернул "
                            + "обычные значения. Другие признаки виртуальной машины не скрывались, поэтому программа "
                            + "всё равно могла повести себя не так, как на обычном компьютере.");
        }

        public Run(boolean executed, String skippedReason, Integer exitCode, boolean timedOut,
                   long durationMillis, String workDir) {
            this(executed, skippedReason, exitCode, timedOut, durationMillis, workDir, false);
        }

        public Run(boolean executed, String skippedReason, Integer exitCode, boolean timedOut,
                   long durationMillis, String workDir, boolean vmHidden) {
            this(executed, skippedReason, exitCode, timedOut, durationMillis, workDir, vmHidden, null);
        }

        /** The mod really ran inside its loader's server (and not java -jar after a fallback). */
        public boolean ranOnServer() {
            return executed && server != null && !server.fellBack();
        }

        Run withServer(ServerMode server) {
            return new Run(executed, skippedReason, exitCode, timedOut, durationMillis, workDir, vmHidden, server, observation, sandbox, client);
        }
    }

    /**
     * The run through the server of the mod's loader (stage 17). Either it happened - then the mod's code really
     * ran on this machine - or it did not, and the scan fell back to an ordinary run with the reason here.
     *
     * @param loader         loader of the server template: «Fabric», «Forge», «NeoForge»; null if it never got that far
     * @param template       the template folder; the template itself is never run, a copy of it is
     * @param ready          the server reached its "Done (...)" line, so the mods were loaded
     * @param fallbackReason non-null if there was no server run and the scan fell back to java -jar
     * @param minecraft      Minecraft version of the template; null - not determined
     * @param loaderVersion  loader version of the template; null - not determined
     * @param java           which Java the server ran on, with its folder
     * @param choice         why this template was taken: from the library by the mod's requirements or given explicitly
     * @param officialSite   on a fallback for want of a fitting template: the official site of the loader, where the
     *                       user downloads the server installer themselves
     * @param console        the end of the server console when the server did not get ready: the report carries what
     *                       the server said, so the reason is visible even if the run folder is gone; null otherwise
     */
    public record ServerMode(String loader, String template, boolean ready, String fallbackReason,
                             String minecraft, String loaderVersion, String java, String choice, String officialSite,
                             String console) {

        public static String title() {
            return Lang.t("Run through the loader server", "Запуск через сервер загрузчика");
        }

        public static String fallbackTitle() {
            return Lang.t("The run through the server did not happen", "Запуск через сервер не состоялся");
        }

        public static String vmReminder() {
            return Lang.t("The server ran on this machine with the user's rights: make such checks in a "
                            + "virtual machine.",
                    "Сервер запускался на этой машине с правами пользователя: такие проверки делайте в "
                            + "виртуальной машине.");
        }

        public ServerMode(String loader, String template, boolean ready, String fallbackReason,
                          String minecraft, String loaderVersion, String java, String choice, String officialSite) {
            this(loader, template, ready, fallbackReason, minecraft, loaderVersion, java, choice, officialSite, null);
        }

        public ServerMode(String loader, String template, boolean ready, String fallbackReason) {
            this(loader, template, ready, fallbackReason, null, null, null, null, null, null);
        }

        static ServerMode fallback(String template, String reason, String officialSite) {
            return new ServerMode(null, template, false, reason, null, null, null, null, officialSite, null);
        }

        public boolean fellBack() {
            return fallbackReason != null;
        }

        public String heading() {
            return fellBack() ? fallbackTitle() : title();
        }

        public String text() { return text(false); }

        public String text(boolean sandbox) {
            if (fellBack()) {
                // A mod without Main-Class did not run at all then: the "verified nothing" notice says so separately.
                return fallbackReason + Lang.t(". Instead the jar was run as usual (java -jar), the mod loader did "
                        + "not call its code.", ". Вместо этого jar запускался как обычно (java -jar), "
                        + "загрузчик мода его код не вызывал.")
                        + (officialSite == null ? "" : Lang.t(" Server installer: ", " Установщик сервера: ")
                        + officialSite + Lang.t(" (opens in the browser).", " (открывается в браузере)."));
            }
            String server = loader + (loaderVersion == null ? "" : " " + loaderVersion)
                    + (minecraft == null ? "" : Lang.t(" for Minecraft ", " для Minecraft ") + minecraft);
            return Lang.t("The " + server + " server ran from a copy of the template ",
                    "Сервер " + server + " запускался из копии шаблона ") + template
                    + (java == null ? "" : Lang.t(" on ", " на ") + java) + (ready
                    ? Lang.t(": the server got ready. This alone does not confirm the mod ran. ",
                            ": сервер готов. Это само по себе не подтверждает запуск мода. ")
                    : Lang.t(": the server did NOT get ready, the mod may never have loaded (see the server output "
                                    + "below and output.log). ",
                            ": сервер НЕ дошёл до готовности, мод мог так и не загрузиться (смотрите вывод сервера "
                                    + "ниже и output.log). "))
                    + (choice == null ? "" : choice + ". ")
                    + (sandbox ? "" : vmReminder())
                    + (ready || console == null ? "" : Lang.t("\n\nWhat the server said before stopping:\n",
                    "\n\nЧто сказал сервер перед остановкой:\n") + console);
        }
    }

    /**
     * Findings from one library package collapsed into a single line. They are not hidden: the counter and
     * the highest risk inside the group stay in the report, and the verdict is computed before collapsing.
     *
     * @param library  name of the library from Libraries
     * @param count    how many findings were collapsed
     * @param maxRisk  the highest risk among them
     * @param examples a few descriptions so it is clear what exactly was collapsed
     */
    public record LibraryGroup(String library, int count, RiskLevel maxRisk, List<String> examples) {
    }

    /**
     * What the server did by itself while loading: defining the classes of Minecraft, remapping them, opening its logs
     * and sockets. These events have no frame of the scanned jar, or the loader only read an ordinary class the mod had
     * mentioned, so they are not the mod's behaviour; they are counted here instead of making thousands of findings.
     * The agent's journal of the run still has every one.
     *
     * @param events   dynamic events of the run that were taken out
     * @param classes  static findings in the classes the server defined by itself that were taken out with them
     * @param maxRisk  the highest risk among everything taken out
     * @param examples one description of each kind of event, the riskiest first
     */
    public record ServerActivity(int events, int classes, RiskLevel maxRisk, List<String> examples) {

        public static String title(boolean client) {
            return client ? Lang.t("Client and loader activity", "События клиента и загрузчика") : title();
        }

        public String text(boolean client) {
            if (!client) return text();
            return Lang.t("Done by the game and the loader, not by the mod · ",
                    "Выполнено игрой и загрузчиком, а не модом · ") + events;
        }

        public static String title() {
            return Lang.t("Folded: the server's own work", "Свёрнуто: работа самого сервера");
        }

        public String text() {
            if (!Lang.russian()) {
                return "The server and the loader did this themselves: either no code of the checked jar was on the "
                        + "stack, or the loader was only reading an ordinary class for it. Events: " + events
                        + (classes > 0 ? ", findings in the server's classes: " + classes : "")
                        + ", highest risk: " + maxRisk + ". They do not affect the verdict.";
            }
            return "Это делали сами сервер и загрузчик: либо кода проверяемого jar в стеке нет, либо загрузчик лишь "
                    + "читал для него обычный класс. Событий: " + events
                    + (classes > 0 ? ", находок в классах сервера: " + classes : "")
                    + ", максимальный риск: " + maxRisk + ". На вердикт они не влияют.";
        }
    }

    /**
     * The jar is mostly foreign library code. Not an accusation by itself: a Kotlin mod carries the standard
     * library. But a share like this means that "how many classes look suspicious" proves nothing here.
     */
    public record Bloat(int libraryClasses, int totalClasses, List<String> libraries, String self) {

        public static String title() {
            return Lang.t("The jar has unusually many library classes", "В jar необычно много библиотечных классов");
        }

        public Bloat(int libraryClasses, int totalClasses, List<String> libraries) {
            this(libraryClasses, totalClasses, libraries, null);
        }

        /** The title of the note; when the jar is the library itself it is not about padding at all. */
        public String heading() {
            return self == null ? title()
                    : Lang.t("The whole jar is the package \"" + self + "\"", "Jar целиком состоит из пакета «" + self + "»");
        }

        public String text() {
            if (self != null && !Lang.russian()) {
                return "All " + totalClasses + " classes (" + libraryClasses + " of them by package name) belong to \""
                        + self + "\". This is \"" + self + "\" itself, not someone else's library inside a mod, so its "
                        + "findings are shown as they are: no risk discount, no folding. A package name can be faked, "
                        + "check the mod against the author's site.";
            }
            if (self != null) {
                return "Все " + totalClasses + " классов (" + libraryClasses + " из них по имени пакета) относятся к «"
                        + self + "». Это сам «" + self + "», а не чужая библиотека внутри мода, поэтому его находки "
                        + "показаны как есть: ни скидки на риск, ни сворачивания. Имя пакета можно подделать, "
                        + "сверяйте мод с сайтом автора.";
            }
            if (!Lang.russian()) {
                return libraryClasses + " of the " + totalClasses + " classes belong to known libraries ("
                        + String.join(", ", libraries) + "). This is how a few own classes are hidden among others: "
                        + "the share of suspicious code in such an archive means nothing, look at the findings, "
                        + "not at their share.";
            }
            return "Из " + totalClasses + " классов " + libraryClasses + " принадлежат известным библиотекам ("
                    + String.join(", ", libraries) + "). Так прячут несколько своих классов среди чужих: "
                    + "доля подозрительного кода в таком архиве ничего не значит, смотрите на находки, "
                    + "а не на их долю.";
        }
    }

    /** Static and dynamic findings in one method; risk takes confirmation by the run into account. */
    public record MethodCorrelation(String className, String methodName, RiskLevel risk,
                                    List<Finding> staticFindings, List<Finding> dynamicFindings) {
    }
}
