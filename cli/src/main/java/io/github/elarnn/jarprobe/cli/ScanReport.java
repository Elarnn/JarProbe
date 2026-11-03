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
 * @param totals      number of all findings by original risk level
 * @param unverified  non-null if the jar is a mod or plugin without Main-Class: running it via java -jar did not execute its code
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
        UnverifiedMod unverified) {

    public record Target(String path, long sizeBytes, String sha256) {
    }

    /**
     * The run verified nothing: the mod has no java -jar entry point, only the loader calls its code.
     *
     * @param modKind what kind of mod: «Fabric», «Forge», «NeoForge» or «плагин (plugin.yml)»
     * @param reason  why the run did not work
     * @param advice  how to check the mod
     */
    public record UnverifiedMod(String modKind, String reason, String advice) {

        public static final String TITLE = "Запуск ничего не проверил: это мод, а не приложение";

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
     */
    public record Run(boolean executed, String skippedReason, Integer exitCode, boolean timedOut,
                      long durationMillis, String workDir, boolean vmHidden) {

        public static final String VM_HIDDEN_TITLE = "Скрытие виртуальной машины: ВКЛЮЧЕНО";
        public static final String VM_HIDDEN_NOTE = "Агент подменял os.name, java.vm.name и java.vm.vendor для проверяемой "
                + "программы: наблюдаемое окружение изменено, программа могла повести себя не так, как на обычной машине.";

        public Run(boolean executed, String skippedReason, Integer exitCode, boolean timedOut,
                   long durationMillis, String workDir) {
            this(executed, skippedReason, exitCode, timedOut, durationMillis, workDir, false);
        }
    }

    /** Static and dynamic findings in one method; risk takes confirmation by the run into account. */
    public record MethodCorrelation(String className, String methodName, RiskLevel risk,
                                    List<Finding> staticFindings, List<Finding> dynamicFindings) {
    }
}
