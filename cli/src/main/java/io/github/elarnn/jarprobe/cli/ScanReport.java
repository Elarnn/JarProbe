package io.github.elarnn.jarprobe.cli;

import io.github.elarnn.jarprobe.core.Finding;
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
 * @param serverActivity non-null if the server run took out what the server did by itself (no code of the jar on the
 *                    stack): it is counted here and is not part of the lists above or of the verdict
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
        ServerActivity serverActivity) {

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

    public record Target(String path, long sizeBytes, String sha256) {
    }

    /**
     * The run verified nothing: the mod has no java -jar entry point, only the loader calls its code.
     *
     * @param modKind what kind of mod: «Fabric», «Forge», «NeoForge» or «плагин (plugin.yml)»
     * @param reason  why the run did not work
     * @param advice  how to check the mod
     * @param title   the heading of the notice
     */
    public record UnverifiedMod(String modKind, String reason, String advice, String title) {

        public static final String TITLE = "Запуск ничего не проверил: это мод, а не приложение";
        public static final String SERVER_TITLE = "Запуск ничего не проверил: сервер не дошёл до готовности";
        public static final String NOT_LOADED_TITLE = "Запуск ничего не проверил: сервер не загрузил мод";

        public UnverifiedMod(String modKind, String reason, String advice) {
            this(modKind, reason, advice, TITLE);
        }

        /** The mod was put into its loader's server, but the server never got ready, so the mod may not have loaded. */
        public static UnverifiedMod serverNotReady(String loader) {
            return new UnverifiedMod(loader,
                    "Сервер " + loader + " не дошёл до готовности за отведённое время или упал при запуске: мод мог так "
                            + "и не загрузиться, и отсутствие поведения ничего не доказывает.",
                    "Откройте output.log в папке запуска: там видно, на чём остановился сервер. Если ему не хватило "
                            + "времени, увеличьте таймаут.",
                    SERVER_TITLE);
        }

        /** The server got ready, but its log does not list the mod: the loader did not start its code. */
        public static UnverifiedMod notLoaded(String loader, String modId) {
            return new UnverifiedMod(loader,
                    "Сервер " + loader + " запустился, но в его журнале нет мода «" + modId + "»: загрузчик не подключил "
                            + "его (например, мод только для клиента или ему не хватает зависимостей). Код мода не "
                            + "выполнялся, и отсутствие поведения ничего не доказывает.",
                    "Откройте latest.log в папке запуска и найдите мод в списке загруженных; в метаданных отчёта смотрите "
                            + "environment и depends. Проверяйте такой мод запуском java -jar или в клиенте на тестовой машине.",
                    NOT_LOADED_TITLE);
        }

        public static UnverifiedMod of(String modKind) {
            return new UnverifiedMod(modKind,
                    "Мод (" + modKind + ") не имеет Main-Class: команда java -jar его не запускает, "
                            + "код мода вызывает только его загрузчик, поэтому при запуске ничего не выполнилось.",
                    "Результат опирается только на статический анализ. Чтобы увидеть поведение мода, запустите его "
                            + "внутри загрузчика на тестовом сервере в виртуальной машине.");
        }
    }

    /**
     * @param executed whether the jar was run; if not, the reason is in skippedReason
     * @param exitCode exit code; null if there was no run or it was interrupted by the timeout
     * @param workDir  run folder: agent events, program output, class dumps
     * @param vmHidden the run was made with the option "hide the virtual machine": the program got substituted
     *                 os.name, java.vm.name and java.vm.vendor, so the environment it observed was changed
     * @param server   non-null if the run through a loader server was requested (stage 17): how it went
     * @param sandbox  non-null if the run in a sandbox was requested (Docker - stage 18, VirtualBox - stage 19): how
     *                 it went
     */
    public record Run(boolean executed, String skippedReason, Integer exitCode, boolean timedOut,
                      long durationMillis, String workDir, boolean vmHidden, ServerMode server, Sandbox sandbox) {

        public static final String VM_HIDDEN_TITLE = "Скрытие виртуальной машины: ВКЛЮЧЕНО";
        public static final String VM_HIDDEN_NOTE = "Агент подменял os.name, java.vm.name и java.vm.vendor для проверяемой "
                + "программы: наблюдаемое окружение изменено, программа могла повести себя не так, как на обычной машине.";

        public Run(boolean executed, String skippedReason, Integer exitCode, boolean timedOut,
                   long durationMillis, String workDir) {
            this(executed, skippedReason, exitCode, timedOut, durationMillis, workDir, false);
        }

        public Run(boolean executed, String skippedReason, Integer exitCode, boolean timedOut,
                   long durationMillis, String workDir, boolean vmHidden) {
            this(executed, skippedReason, exitCode, timedOut, durationMillis, workDir, vmHidden, null);
        }

        public Run(boolean executed, String skippedReason, Integer exitCode, boolean timedOut,
                   long durationMillis, String workDir, boolean vmHidden, ServerMode server) {
            this(executed, skippedReason, exitCode, timedOut, durationMillis, workDir, vmHidden, server, null);
        }

        /** The mod really ran inside its loader's server (and not java -jar after a fallback). */
        public boolean ranOnServer() {
            return executed && server != null && !server.fellBack();
        }

        Run withServer(ServerMode server) {
            return new Run(executed, skippedReason, exitCode, timedOut, durationMillis, workDir, vmHidden, server,
                    sandbox);
        }

        Run withSandbox(Sandbox sandbox) {
            return new Run(executed, skippedReason, exitCode, timedOut, durationMillis, workDir, vmHidden, server,
                    sandbox);
        }
    }

    /**
     * The run in a sandbox: a Docker container without network, with a read-only system and without privileges
     * (stage 18), or a throwaway clone of a VirtualBox machine without network adapters and shared folders (stage 19).
     * Either one has fake personal data in its home folder. Or the jar did not run at all: a sandbox that was asked
     * for and is not there never turns into a run on this machine.
     *
     * @param kind          which sandbox
     * @param source        what the run was made from: the Docker image (a fixed official one, never one from the
     *                      input), or the VirtualBox machine of the user and its snapshot
     * @param sourceId      the id of the Docker image in the local Docker, so it is clear what exactly ran; for
     *                      VirtualBox the type of the guest system; null - not known
     * @param version       the version of the Docker engine or of VirtualBox; null - it was not reached
     * @param measures      the isolation the sandbox had, in words
     * @param refusedReason non-null if the sandbox was not available: then the jar was not started anywhere
     * @param leftover      VirtualBox: the clone that could not be deleted after the run; null - nothing is left
     */
    public record Sandbox(Kind kind, String source, String sourceId, String version, List<String> measures,
                          String refusedReason, String leftover) {

        public enum Kind {
            DOCKER("Запуск в песочнице Docker", "Песочница Docker недоступна — jar не запускался"),
            VIRTUALBOX("Запуск в виртуальной машине VirtualBox", "Песочница VirtualBox недоступна — jar не запускался");

            private final String title;
            private final String refusedTitle;

            Kind(String title, String refusedTitle) {
                this.title = title;
                this.refusedTitle = refusedTitle;
            }

            public String title() {
                return title;
            }

            public String refusedTitle() {
                return refusedTitle;
            }
        }

        public static final String LINUX_NOTE = "Внутри контейнера Linux: поведение, рассчитанное только на Windows "
                + "(пути %APPDATA%, реестр, .exe), может не проявиться. В домашней папке контейнера лежали фейковые "
                + "данные (Discord, браузеры, лаунчер Minecraft, SSH) — попытки их прочитать видны в находках.";
        public static final String VM_NOTE = "Машина VirtualBox узнаваема изнутри (Guest Additions, оборудование "
                + "VirtualBox): код, который проверяет окружение, мог затаиться.";

        public Sandbox {
            measures = measures == null ? List.of() : List.copyOf(measures);
        }

        static Sandbox refused(Kind kind, String source, String version, String reason) {
            return new Sandbox(kind, source, null, version, List.of(), reason, null);
        }

        public boolean refused() {
            return refusedReason != null;
        }

        Sandbox withLeftover(String leftover) {
            return new Sandbox(kind, source, sourceId, version, measures, refusedReason, leftover);
        }

        public String heading() {
            return refused() ? kind.refusedTitle() : kind.title();
        }

        public String text() {
            if (refused()) {
                return refusedReason + ". Обычный запуск на этой машине не выполнялся: была запрошена песочница, "
                        + "поэтому без неё jar не запускается. Результат опирается только на статический анализ."
                        + leftoverNote();
            }
            if (kind == Kind.VIRTUALBOX) {
                return "Связанный клон машины " + source + (sourceId == null ? "" : ", гость " + sourceId)
                        + (version == null ? "" : ", VirtualBox " + version) + ". Изоляция: "
                        + String.join("; ", measures) + ". " + VM_NOTE + leftoverNote();
            }
            return "Контейнер из образа " + source + (sourceId == null ? "" : " (" + shortId(sourceId) + ")")
                    + (version == null ? "" : ", Docker " + version) + ". Изоляция: "
                    + String.join("; ", measures) + ". " + LINUX_NOTE;
        }

        private String leftoverNote() {
            return leftover == null ? "" : " ВНИМАНИЕ: клон " + leftover + " удалить не удалось — удалите его сами: "
                    + "VBoxManage unregistervm " + leftover + " --delete.";
        }

        private static String shortId(String id) {
            String hex = id.startsWith("sha256:") ? id.substring("sha256:".length()) : id;
            return "sha256:" + hex.substring(0, Math.min(12, hex.length()));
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

        public static final String TITLE = "Запуск через сервер загрузчика";
        public static final String FALLBACK_TITLE = "Запуск через сервер не состоялся";
        public static final String VM_REMINDER = "Код мода реально выполнялся на этой машине с правами пользователя: "
                + "такие проверки делайте в виртуальной машине.";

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
            return fellBack() ? FALLBACK_TITLE : TITLE;
        }

        public String text() {
            if (fellBack()) {
                // A mod without Main-Class did not run at all then: the "verified nothing" notice says so separately.
                return fallbackReason + ". Вместо этого jar запускался как обычно (java -jar), "
                        + "загрузчик мода его код не вызывал."
                        + (officialSite == null ? "" : " Установщик сервера: " + officialSite
                        + " (открывается в браузере).");
            }
            String server = loader + (loaderVersion == null ? "" : " " + loaderVersion)
                    + (minecraft == null ? "" : " для Minecraft " + minecraft);
            return "Сервер " + server + " запускался из копии шаблона " + template
                    + (java == null ? "" : " на " + java) + (ready
                    ? ": сервер дошёл до готовности, моды загружены. "
                    : ": сервер НЕ дошёл до готовности, мод мог так и не загрузиться (смотрите вывод сервера ниже и output.log). ")
                    + (choice == null ? "" : choice + ". ")
                    + VM_REMINDER
                    + (ready || console == null ? "" : "\n\nЧто сказал сервер перед остановкой:\n" + console);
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
     * and sockets. In none of these events there is a frame of the scanned jar, so they are not the mod's behaviour;
     * they are counted here instead of making thousands of findings. The agent's journal of the run still has every one.
     *
     * @param events   dynamic events of the run that were taken out
     * @param classes  static findings in the classes the server defined by itself that were taken out with them
     * @param maxRisk  the highest risk among everything taken out
     * @param examples one description of each kind of event, the riskiest first
     */
    public record ServerActivity(int events, int classes, RiskLevel maxRisk, List<String> examples) {

        public static final String TITLE = "Свёрнуто: работа самого сервера";

        public String text() {
            return "В этих событиях нет ни одного кадра стека из классов проверяемого jar: их выполнял сам сервер и "
                    + "загрузчик, а не мод. Событий: " + events
                    + (classes > 0 ? ", находок в классах сервера: " + classes : "")
                    + ", максимальный риск: " + maxRisk + ". На вердикт они не влияют; если код мода окажется в стеке "
                    + "такого события, оно сразу попадёт в обычные списки. Полный журнал — events.jsonl в папке запуска.";
        }
    }

    /**
     * The jar is mostly foreign library code. Not an accusation by itself: a Kotlin mod carries the standard
     * library. But a share like this means that "how many classes look suspicious" proves nothing here.
     */
    public record Bloat(int libraryClasses, int totalClasses, List<String> libraries, String self) {

        public static final String TITLE = "В jar необычно много библиотечных классов";

        public Bloat(int libraryClasses, int totalClasses, List<String> libraries) {
            this(libraryClasses, totalClasses, libraries, null);
        }

        /** The title of the note; when the jar is the library itself it is not about padding at all. */
        public String heading() {
            return self == null ? TITLE : "Jar целиком состоит из пакета «" + self + "»";
        }

        public String text() {
            if (self != null) {
                return "Все " + totalClasses + " классов (" + libraryClasses + " из них по имени пакета) относятся к «"
                        + self + "». Это сам «" + self + "», а не чужая библиотека внутри мода, поэтому его находки "
                        + "показаны как есть: ни скидки на риск, ни сворачивания. Имя пакета можно подделать, "
                        + "сверяйте мод с сайтом автора.";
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
