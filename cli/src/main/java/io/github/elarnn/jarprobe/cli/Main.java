package io.github.elarnn.jarprobe.cli;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

/** java -jar scanner.jar scan &lt;file.jar&gt; [options] */
public final class Main {

    private static final String USAGE = """
            Использование:
              java -jar scanner.jar scan <файл.jar> [--timeout <секунд>] [--json <файл>] [--html <файл>] [--static-only] [--hide-vm]
                   [--server] [--server-templates <папка>] [--server-template <папка>]
                   [--install-server --accept-minecraft-eula]

              --timeout <секунд>  сколько ждать завершения запущенного jar (по умолчанию 20, с сервером 300)
              --json <файл>       дополнительно сохранить отчёт в JSON
              --html <файл>       дополнительно сохранить самодостаточный HTML-отчёт
              --static-only       не запускать jar, только статический анализ
              --hide-vm           агент подставит нейтральные os.name, java.vm.name, java.vm.vendor, чтобы проверка
                                  виртуальной машины не остановила программу (меняет наблюдаемое окружение)
              --server            только для модов Minecraft: запустить мод внутри копии подготовленного сервера
                                  Fabric/Forge/NeoForge из библиотеки шаблонов: берётся самый новый, подходящий
                                  по требованиям мода (шаблон не меняется и не запускается; загрузчик мода и
                                  шаблона должен совпадать). Плагины и обычные jar так не проверяются
              --server-templates <папка>
                                  библиотека шаблонов (по умолчанию ~/.jarprobe/servers): подпапки вида
                                  <загрузчик>-<версия Minecraft>-<версия загрузчика>; включает --server
              --server-template <папка>
                                  взять этот шаблон вместо выбора из библиотеки; включает --server
              --install-server    если подходящего шаблона в библиотеке нет — скачать официальный установщик
                                  загрузчика (только с официальных хостов, только по https) и установить сервер
                                  в библиотеку. Если на машине нет подходящей Java, так же скачивается
                                  Eclipse Temurin (в ~/.jarprobe/java). Требует --accept-minecraft-eula;
                                  включает --server
              --accept-minecraft-eula
                                  вы принимаете лицензию Minecraft (https://aka.ms/MinecraftEULA). Без этого флага
                                  JarProbe ничего не скачивает и не создаёт eula.txt
            """;

    private static final String RUN_WARNING = """
            Внимание: динамический анализ запускает проверяемый jar на этом компьютере. Агент только
            наблюдает и ничего не блокирует. Подозрительные файлы проверяйте в виртуальной машине
            или с флагом --static-only.
            """;

    private static final String INSTALL_WARNING = """
            Внимание: с --install-server JarProbe скачает официальный установщик загрузчика (только с
            официальных хостов Mojang, FabricMC, MinecraftForge и NeoForged, только по https, с проверкой
            опубликованного sha1) и запустит его — установщик сам докачает Minecraft и библиотеки.
            Если подходящей Java нет, сначала будет скачан Eclipse Temurin (api.adoptium.net и GitHub,
            проверка sha256) в ~/.jarprobe/java.
            Серверный jar Minecraft принадлежит Mojang и остаётся только в вашей библиотеке шаблонов.
            Лицензию Minecraft вы приняли флагом --accept-minecraft-eula: eula.txt создаётся только из-за него.
            """;

    private static final String SERVER_WARNING = """
            Внимание: мод будет запущен внутри сервера загрузчика — его код реально выполнится
            на этом компьютере с правами пользователя. Делайте такие проверки в виртуальной машине.
            """;

    private Main() {
    }

    public static void main(String[] args) {
        System.exit(run(args, System.out, System.err));
    }

    /** Exit codes: 0 - report built, 1 - invalid arguments, 2 - scan error. */
    static int run(String[] args, PrintStream out, PrintStream err) {
        if (args.length < 2 || !args[0].equals("scan")) {
            print(err, USAGE);
            return 1;
        }
        Path target;
        Path json = null;
        Path htmlFile = null;
        Duration timeout = null;
        Path serverTemplate = null;
        Path serverTemplates = null;
        boolean installServer = false;
        boolean eulaAccepted = false;
        boolean viaServer = false;
        boolean staticOnly = false;
        boolean hideVm = false;
        try {
            target = Path.of(args[1]);
            for (int i = 2; i < args.length; i++) {
                switch (args[i]) {
                    case "--timeout" -> timeout = Duration.ofSeconds(positive(value(args, ++i)));
                    case "--json" -> json = Path.of(value(args, ++i));
                    case "--html" -> htmlFile = Path.of(value(args, ++i));
                    case "--static-only" -> staticOnly = true;
                    case "--hide-vm" -> hideVm = true;
                    case "--server" -> viaServer = true;
                    case "--server-templates" -> serverTemplates = Path.of(value(args, ++i));
                    case "--server-template" -> serverTemplate = Path.of(value(args, ++i));
                    case "--install-server" -> installServer = true;
                    case "--accept-minecraft-eula" -> eulaAccepted = true;
                    default -> throw new IllegalArgumentException("неизвестный параметр " + args[i]);
                }
            }
        } catch (IllegalArgumentException e) {
            // InvalidPathException - an invalid path - also lands here.
            print(err, "Ошибка: " + e.getMessage() + System.lineSeparator() + USAGE);
            return 1;
        }
        if (!Files.isRegularFile(target)) {
            print(err, "Файл не найден: " + target.toAbsolutePath() + System.lineSeparator());
            return 1;
        }
        viaServer = viaServer || serverTemplate != null || serverTemplates != null || installServer;
        if (installServer && !eulaAccepted) {
            // The licence is accepted by the user, never by JarProbe: without the flag nothing is downloaded.
            print(err, "Ошибка: --install-server требует --accept-minecraft-eula — лицензию Minecraft "
                    + "(https://aka.ms/MinecraftEULA) принимаете вы, а не JarProbe"
                    + System.lineSeparator() + USAGE);
            return 1;
        }
        if (timeout == null) {
            timeout = viaServer ? Scan.DEFAULT_SERVER_TIMEOUT : Scan.DEFAULT_TIMEOUT;
        }
        if (!staticOnly) {
            print(err, viaServer ? SERVER_WARNING : RUN_WARNING);
            if (installServer) {
                print(err, INSTALL_WARNING);
            }
        }

        try {
            Scan.Options options = new Scan.Options(timeout, staticOnly, null, hideVm, viaServer, serverTemplate,
                    serverTemplates, installServer, eulaAccepted);
            ScanReport report = Scan.run(target, options, phase -> {
            }, step -> print(err, step + System.lineSeparator()));
            print(out, TextReport.render(report));
            if (json != null) {
                JsonReport.write(report, json);
                print(err, "JSON-отчёт: " + json.toAbsolutePath() + System.lineSeparator());
            }
            if (htmlFile != null) {
                HtmlReport.write(report, htmlFile);
                print(err, "HTML-отчёт: " + htmlFile.toAbsolutePath() + System.lineSeparator());
            }
            return 0;
        } catch (IOException e) {
            print(err, "Ошибка сканирования " + target + ": " + e.getMessage() + System.lineSeparator());
            return 2;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            print(err, "Сканирование прервано" + System.lineSeparator());
            return 2;
        }
    }

    private static String value(String[] args, int index) {
        if (index >= args.length) {
            throw new IllegalArgumentException("у параметра " + args[index - 1] + " нет значения");
        }
        return args[index];
    }

    private static long positive(String text) {
        try {
            long value = Long.parseLong(text);
            if (value > 0) {
                return value;
            }
        } catch (NumberFormatException ignored) {
            // below - a generic message
        }
        throw new IllegalArgumentException("таймаут должен быть целым числом секунд больше нуля: " + text);
    }

    private static void print(PrintStream stream, String text) {
        stream.print(ConsoleText.forCharset(text, stream.charset()));
        stream.flush();
    }
}
