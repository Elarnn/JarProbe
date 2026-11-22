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
                   [--install-server --accept-minecraft-eula] [--sandbox docker [--docker-pull]]
                   [--sandbox virtualbox --vbox-vm <машина> --vbox-user <пользователь> [--vbox-password-file <файл>]
                    [--vbox-snapshot <снимок>]]

              --timeout <секунд>  сколько ждать завершения запущенного jar (по умолчанию 20, с сервером 300)
              --json <файл>       дополнительно сохранить отчёт в JSON
              --html <файл>       дополнительно сохранить самодостаточный HTML-отчёт
              --static-only       не запускать jar, только статический анализ
              --hide-vm           агент подставит нейтральные os.name, java.vm.name, java.vm.vendor, чтобы проверка
                                  виртуальной машины не остановила программу (меняет наблюдаемое окружение)
              --server            запустить мод внутри копии подготовленного сервера Fabric/Forge/NeoForge из
                                  библиотеки шаблонов: берётся самый новый, подходящий по требованиям мода
                                  (шаблон не меняется и не запускается; загрузчик мода и шаблона должен совпадать)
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
              --sandbox docker    запустить jar не на этом компьютере, а в контейнере Docker: без сети, система
                                  только для чтения, без привилегий, от непривилегированного пользователя, с лимитами
                                  памяти и процессов и с фейковыми личными данными в домашней папке. Docker должен
                                  быть установлен и запущен; если его нет, jar не запускается вовсе.
                                  Не сочетается с --server
              --docker-pull       разрешить Docker скачать официальный образ eclipse-temurin:21-jre с Docker Hub,
                                  если его ещё нет (около 100 МБ). Без флага JarProbe ничего не скачивает
              --sandbox virtualbox
                                  запустить jar в одноразовом связанном клоне вашей машины VirtualBox: у клона
                                  отключены все сетевые адаптеры, общие папки, буфер обмена, перетаскивание, USB
                                  и порты, он работает без окна и удаляется после прогона. Нужен VirtualBox 7 и
                                  машина с Guest Additions, Java 17+ в системном PATH, пользователем и снимком
                                  чистого состояния. JarProbe ничего не скачивает; если VirtualBox или машина
                                  недоступны, jar не запускается вовсе. Не сочетается с --server
              --vbox-vm <машина>  имя или UUID машины VirtualBox; сама машина и её снимок не меняются
              --vbox-snapshot <снимок>
                                  снимок, из которого делается клон (по умолчанию текущий снимок машины)
              --vbox-user <пользователь>
                                  пользователь гостя, от которого запускается jar
              --vbox-password-file <файл>
                                  файл, первая строка которого — пароль этого пользователя (без файла пароль
                                  пустой). В командную строку пароль не передаётся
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

    private static final String SANDBOX_WARNING = """
            Песочница Docker: jar запускается в контейнере без сети и без доступа к вашим файлам.
            Контейнер использует ядро этой машины — это сильная, но не абсолютная изоляция; для
            заведомо опасных файлов надёжнее виртуальная машина. Контейнер Linux: поведение,
            рассчитанное только на Windows, может не проявиться.
            """;

    private static final String VIRTUALBOX_WARNING = """
            Песочница VirtualBox: jar запускается в одноразовом клоне вашей машины без сети, общих папок
            и буфера обмена; клон удаляется после прогона. Не держите в этой машине настоящих учётных
            записей и данных. Машина VirtualBox узнаваема изнутри — код, проверяющий окружение, может
            затаиться.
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
        boolean docker = false;
        boolean dockerPull = false;
        boolean virtualBox = false;
        String vboxVm = null;
        String vboxSnapshot = null;
        String vboxUser = null;
        Path vboxPasswordFile = null;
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
                    case "--sandbox" -> {
                        String kind = value(args, ++i);
                        switch (kind) {
                            case "docker" -> docker = true;
                            case "virtualbox" -> virtualBox = true;
                            default -> throw new IllegalArgumentException("неизвестная песочница " + kind
                                    + " (есть docker и virtualbox)");
                        }
                    }
                    case "--docker-pull" -> dockerPull = true;
                    case "--vbox-vm" -> vboxVm = value(args, ++i);
                    case "--vbox-snapshot" -> vboxSnapshot = value(args, ++i);
                    case "--vbox-user" -> vboxUser = value(args, ++i);
                    case "--vbox-password-file" -> vboxPasswordFile = Path.of(value(args, ++i));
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
        if (dockerPull && !docker) {
            print(err, "Ошибка: --docker-pull имеет смысл только с --sandbox docker" + System.lineSeparator() + USAGE);
            return 1;
        }
        if (docker && (viaServer || staticOnly)) {
            print(err, "Ошибка: --sandbox docker не сочетается с " + (staticOnly ? "--static-only" : "--server")
                    + System.lineSeparator() + USAGE);
            return 1;
        }
        if (docker && virtualBox) {
            print(err, "Ошибка: выберите одну песочницу — docker или virtualbox" + System.lineSeparator() + USAGE);
            return 1;
        }
        boolean vboxFlags = vboxVm != null || vboxSnapshot != null || vboxUser != null || vboxPasswordFile != null;
        if (vboxFlags && !virtualBox) {
            print(err, "Ошибка: флаги --vbox-* имеют смысл только с --sandbox virtualbox" + System.lineSeparator()
                    + USAGE);
            return 1;
        }
        VirtualBoxSandbox.Machine machine = null;
        if (virtualBox) {
            if (viaServer || staticOnly) {
                print(err, "Ошибка: --sandbox virtualbox не сочетается с " + (staticOnly ? "--static-only" : "--server")
                        + System.lineSeparator() + USAGE);
                return 1;
            }
            if (vboxVm == null || vboxUser == null) {
                print(err, "Ошибка: для --sandbox virtualbox нужны --vbox-vm и --vbox-user" + System.lineSeparator()
                        + USAGE);
                return 1;
            }
            try {
                machine = new VirtualBoxSandbox.Machine(vboxVm, vboxSnapshot, vboxUser, password(vboxPasswordFile));
            } catch (IOException e) {
                print(err, "Ошибка: не удалось прочитать файл пароля " + vboxPasswordFile + ": " + e.getMessage()
                        + System.lineSeparator());
                return 1;
            } catch (IllegalArgumentException e) {
                print(err, "Ошибка: " + e.getMessage() + System.lineSeparator() + USAGE);
                return 1;
            }
        }
        if (timeout == null) {
            timeout = viaServer ? Scan.DEFAULT_SERVER_TIMEOUT : Scan.DEFAULT_TIMEOUT;
        }
        if (!staticOnly) {
            print(err, docker ? SANDBOX_WARNING : virtualBox ? VIRTUALBOX_WARNING
                    : viaServer ? SERVER_WARNING : RUN_WARNING);
            if (installServer) {
                print(err, INSTALL_WARNING);
            }
        }

        try {
            Scan.Options options = docker
                    ? Scan.Options.docker(timeout, null, hideVm, dockerPull)
                    : virtualBox
                    ? Scan.Options.virtualBox(timeout, null, hideVm, machine)
                    : new Scan.Options(timeout, staticOnly, null, hideVm, viaServer, serverTemplate,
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

    /** The first line of the file: the password never goes onto the command line. No file - an empty password. */
    private static String password(Path file) throws IOException {
        if (file == null) {
            return "";
        }
        return Files.readString(file).lines().findFirst().orElse("");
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
