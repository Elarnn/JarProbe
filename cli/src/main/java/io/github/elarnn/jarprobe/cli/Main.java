/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli;

import io.github.elarnn.jarprobe.core.Lang;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;

/** java -jar scanner.jar scan &lt;file.jar&gt; [options] */
public final class Main {

    private static String usage() {
        return Lang.t("""
                Usage:
                  java -jar scanner.jar batch <folder> [--modrinth] [--json <file>]
                  java -jar scanner.jar update-signatures
                  java -jar scanner.jar scan <file.jar> [--timeout <seconds>] [--json <file>] [--html <file>] [--static-only]
                       [--hide-vm] [--server] [--server-templates <folder>] [--server-template <folder>]
                       [--install-server --accept-minecraft-eula] [--lang en|ru]

                  --timeout <seconds> how long to wait for the started jar to finish (20 by default, 300 with a server)
                  --json <file>       also save the report as JSON
                  --html <file>       also save a self-contained HTML report
                  --modrinth          send SHA-512 to Modrinth to check publication
                  --sandbox           Ubuntu / WSL 2, automatic setup with verified downloads (sandbox-setup)
                  --static-only       do not run the jar, static analysis only
                  --hide-vm           the agent substitutes neutral os.name, java.vm.name, java.vm.vendor so that a
                                      virtual machine check does not stop the program (changes the observed environment)
                  --server            Minecraft mods only: run the mod inside a copy of a prepared Fabric/Forge/NeoForge
                                      server from the template library: the newest one that fits the mod's requirements
                                      is taken (the template is not changed and not run; the loader of the mod and of
                                      the template must match). Plugins and ordinary jars are not checked this way
                  --server-templates <folder>
                                      the template library (~/.jarprobe/servers by default): subfolders named
                                      <loader>-<Minecraft version>-<loader version>; turns on --server
                  --server-template <folder>
                                      take this template instead of choosing from the library; turns on --server
                  --install-server    if the library has no fitting template, download the official installer of the
                                      loader (only from the official hosts, only over https) and install a server into
                                      the library. If the machine has no fitting Java, Eclipse Temurin is downloaded
                                      the same way (into ~/.jarprobe/java). Requires --accept-minecraft-eula; turns on
                                      --server
                  --accept-minecraft-eula
                                      you accept the Minecraft licence (https://aka.ms/MinecraftEULA). Without this flag
                                      JarProbe downloads nothing and creates no eula.txt
                  --lang en|ru        the language of the messages and the report (English by default)
                """, """
                Использование:
                  java -jar scanner.jar batch <folder> [--modrinth] [--json <file>]
                  java -jar scanner.jar update-signatures
                  java -jar scanner.jar scan <файл.jar> [--timeout <секунд>] [--json <файл>] [--html <файл>] [--static-only]
                       [--hide-vm] [--server] [--server-templates <папка>] [--server-template <папка>]
                       [--install-server --accept-minecraft-eula] [--lang en|ru]

                  --timeout <секунд>  сколько ждать завершения запущенного jar (по умолчанию 20, с сервером 300)
                  --json <файл>       дополнительно сохранить отчёт в JSON
                  --html <файл>       дополнительно сохранить самодостаточный HTML-отчёт
                  --modrinth          сверить SHA-512 с публикациями Modrinth
                  --sandbox           Ubuntu / WSL 2, автозагрузка проверенных пакетов (sandbox-setup)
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
                  --lang en|ru        язык сообщений и отчёта (по умолчанию английский)
                """);
    }

    private static String runWarning() {
        return Lang.t("""
                Warning: dynamic analysis runs the checked jar on this computer. The agent only watches
                and blocks nothing. Check suspicious files in a virtual machine or with --static-only.
                """, """
                Внимание: динамический анализ запускает проверяемый jar на этом компьютере. Агент только
                наблюдает и ничего не блокирует. Подозрительные файлы проверяйте в виртуальной машине
                или с флагом --static-only.
                """);
    }

    private static String installWarning() {
        return Lang.t("""
                Warning: with --install-server JarProbe downloads the official loader installer (only from
                the official hosts of Mojang, FabricMC, MinecraftForge and NeoForged, only over https, checking
                the published sha1) and runs it - the installer itself downloads Minecraft and the libraries.
                If there is no fitting Java, Eclipse Temurin is downloaded first (api.adoptium.net and GitHub,
                checking sha256) into ~/.jarprobe/java.
                The Minecraft server jar belongs to Mojang and stays only in your template library.
                You accepted the Minecraft licence with --accept-minecraft-eula: eula.txt is created only because of it.
                """, """
                Внимание: с --install-server JarProbe скачает официальный установщик загрузчика (только с
                официальных хостов Mojang, FabricMC, MinecraftForge и NeoForged, только по https, с проверкой
                опубликованного sha1) и запустит его — установщик сам докачает Minecraft и библиотеки.
                Если подходящей Java нет, сначала будет скачан Eclipse Temurin (api.adoptium.net и GitHub,
                проверка sha256) в ~/.jarprobe/java.
                Серверный jar Minecraft принадлежит Mojang и остаётся только в вашей библиотеке шаблонов.
                Лицензию Minecraft вы приняли флагом --accept-minecraft-eula: eula.txt создаётся только из-за него.
                """);
    }

    private static String serverWarning() {
        return Lang.t("""
                Warning: the mod will run inside the loader server - its code really runs on this
                computer with the user's rights. Make such checks in a virtual machine.
                """, """
                Внимание: мод будет запущен внутри сервера загрузчика — его код реально выполнится
                на этом компьютере с правами пользователя. Делайте такие проверки в виртуальной машине.
                """);
    }

    private Main() {
    }

    public static void main(String[] args) {
        System.exit(run(args, System.out, System.err));
    }

    /**
     * Exit codes: 0 - report built, 1 - invalid arguments, 2 - scan error. --lang holds for this call only: the
     * language before it comes back afterwards (the tests call run one after another in one JVM).
     */
    static int run(String[] args, PrintStream out, PrintStream err) {
        Lang before = Lang.current();
        try {
            int index = Arrays.asList(args).indexOf("--lang");
            if (index >= 0) {
                if (index + 1 >= args.length) {
                    print(err, "Error: --lang has no value (en or ru)" + System.lineSeparator() + usage());
                    return 1;
                }
                try {
                    Lang.set(Lang.of(args[index + 1]));
                } catch (IllegalArgumentException e) {
                    print(err, "Error: " + e.getMessage() + System.lineSeparator() + usage());
                    return 1;
                }
            }
            if (args.length > 0 && args[0].equals("sandbox-setup")) {
                try {
                    LinuxSandbox.prepare(step -> print(err, step + System.lineSeparator()));
                    print(out, Lang.t("Sandbox ready", "Песочница готова") + System.lineSeparator());
                    return 0;
                } catch (IOException | InterruptedException e) {
                    if (e instanceof InterruptedException) Thread.currentThread().interrupt();
                    print(err, e.getMessage() + System.lineSeparator());
                    return 2;
                }
            }
            return scan(args, out, err);
        } finally {
            Lang.set(before);
        }
    }

    private static int scan(String[] args, PrintStream out, PrintStream err) {
        if (args.length == 1 && args[0].equals("update-signatures")) {
            try {
                print(out,SignatureUpdates.refresh()+System.lineSeparator());
                return 0;
            } catch (IOException | IllegalArgumentException | InterruptedException ex) {
                if (ex instanceof InterruptedException) Thread.currentThread().interrupt();
                print(err,Lang.t("Update failed · ","Ошибка обновления · ")+ex.getMessage()+System.lineSeparator());
                return 2;
            }
        }
        if (args.length>=2 && args[0].equals("batch")) {
            try {
                boolean check = false;
                Path output = null;
                for (int i=2;i<args.length;i++) {
                    switch (args[i]) {
                        case "--json" -> output = Path.of(value(args,++i));
                        case "--modrinth" -> check = true;
                        case "--lang" -> i++;
                        default -> throw new IllegalArgumentException(args[i]);
                    }
                }
                var rows = BatchScan.run(java.util.List.of(Path.of(args[1])),check,(i,n)->{});
                for (var row : rows) {
                    String result = row.error()!=null ? "ERROR "+row.error()
                            : row.points()+"/100 "+row.band()+" "+row.family();
                    print(out,result+"  "+row.file()+System.lineSeparator());
                }
                if (output!=null) BatchScan.write(rows,output);
                return rows.stream().anyMatch(row -> row.error()!=null) ? 2 : 0;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return 2;
            } catch (IOException | IllegalArgumentException e) {
                print(err,e.getMessage()+System.lineSeparator());
                return e instanceof IOException ? 2 : 1;
            }
        }
        if (args.length < 2 || !args[0].equals("scan")) {
            print(err, usage());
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
        boolean modrinth = false;
        boolean staticOnly = false;
        boolean sandbox = false;
        boolean hideVm = false;
        try {
            target = Path.of(args[1]);
            for (int i = 2; i < args.length; i++) {
                switch (args[i]) {
                    case "--timeout" -> timeout = Duration.ofSeconds(positive(value(args, ++i)));
                    case "--json" -> json = Path.of(value(args, ++i));
                    case "--html" -> htmlFile = Path.of(value(args, ++i));
                    case "--modrinth" -> modrinth = true;
                    case "--sandbox" -> sandbox = true;
                    case "--static-only" -> staticOnly = true;
                    case "--hide-vm" -> hideVm = true;
                    case "--server" -> viaServer = true;
                    case "--server-templates" -> serverTemplates = Path.of(value(args, ++i));
                    case "--server-template" -> serverTemplate = Path.of(value(args, ++i));
                    case "--install-server" -> installServer = true;
                    case "--accept-minecraft-eula" -> eulaAccepted = true;
                    // Already applied in run.
                    case "--lang" -> i++;
                    default -> throw new IllegalArgumentException(Lang.t("unknown option ", "неизвестный параметр ")
                            + args[i]);
                }
            }
        } catch (IllegalArgumentException e) {
            // InvalidPathException - an invalid path - also lands here.
            print(err, Lang.t("Error: ", "Ошибка: ") + e.getMessage() + System.lineSeparator() + usage());
            return 1;
        }
        if (!Files.isRegularFile(target)) {
            print(err, Lang.t("File not found: ", "Файл не найден: ") + target.toAbsolutePath()
                    + System.lineSeparator());
            return 1;
        }
        viaServer = viaServer || serverTemplate != null || serverTemplates != null || installServer;
        if (sandbox && (installServer || staticOnly)) {
            print(err, "--sandbox conflicts with --install-server / --static-only\n");
            return 1;
        }
        if (installServer && !eulaAccepted) {
            // The licence is accepted by the user, never by JarProbe: without the flag nothing is downloaded.
            print(err, Lang.t("Error: --install-server requires --accept-minecraft-eula - you accept the Minecraft "
                            + "licence (https://aka.ms/MinecraftEULA), not JarProbe",
                    "Ошибка: --install-server требует --accept-minecraft-eula — лицензию Minecraft "
                            + "(https://aka.ms/MinecraftEULA) принимаете вы, а не JarProbe")
                    + System.lineSeparator() + usage());
            return 1;
        }
        if (timeout == null) {
            timeout = viaServer ? Scan.DEFAULT_SERVER_TIMEOUT : Scan.DEFAULT_TIMEOUT;
            if (sandbox) {
                try {
                    if (io.github.elarnn.jarprobe.cli.loader.ModLoaderDetector.detect(target).isPresent())
                        timeout = Scan.DEFAULT_SERVER_TIMEOUT;
                } catch (IOException ignored) {
                    // Scan reports the unreadable file.
                }
            }
        }
        if (!staticOnly && !sandbox) {
            print(err, viaServer ? serverWarning() : runWarning());
            if (installServer) {
                print(err, installWarning());
            }
        }

        try {
            Scan.Options options = new Scan.Options(timeout, staticOnly, null, hideVm, viaServer, serverTemplate,
                    serverTemplates, installServer, eulaAccepted).withModrinth(modrinth).withSandbox(sandbox);
            ScanReport report = Scan.run(target, options, phase -> {
            }, step -> print(err, step + System.lineSeparator()));
            print(out, TextReport.render(report));
            if (json != null) {
                JsonReport.write(report, json);
                print(err, Lang.t("JSON report: ", "JSON-отчёт: ") + json.toAbsolutePath() + System.lineSeparator());
            }
            if (htmlFile != null) {
                HtmlReport.write(report, htmlFile);
                print(err, Lang.t("HTML report: ", "HTML-отчёт: ") + htmlFile.toAbsolutePath() + System.lineSeparator());
            }
            return sandbox && !report.run().executed() ? 2 : 0;
        } catch (IOException e) {
            print(err, Lang.t("Error scanning ", "Ошибка сканирования ") + target + ": " + e.getMessage() + System.lineSeparator());
            return 2;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            print(err, Lang.t("Scan interrupted", "Сканирование прервано") + System.lineSeparator());
            return 2;
        }
    }

    private static String value(String[] args, int index) {
        if (index >= args.length) {
            throw new IllegalArgumentException(Lang.t("the option " + args[index - 1] + " has no value",
                    "у параметра " + args[index - 1] + " нет значения"));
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
        throw new IllegalArgumentException(Lang.t("the timeout must be a whole number of seconds above zero: ",
                "таймаут должен быть целым числом секунд больше нуля: ") + text);
    }

    private static void print(PrintStream stream, String text) {
        stream.print(ConsoleText.forCharset(text, stream.charset()));
        stream.flush();
    }
}
