package io.github.elarnn.jarprobe.cli.loader.install;

import io.github.elarnn.jarprobe.cli.loader.LoaderType;
import io.github.elarnn.jarprobe.cli.loader.Version;

import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * What exactly will be downloaded and installed (stage 17c) - everything the user has to see before they agree:
 * the loader and its version, the address, the host and the size of the installer, where the server will be put
 * and on which Java it will run afterwards.
 *
 * Nothing is downloaded while a plan is only being shown.
 *
 * @param installerBytes the size of the installer; -1 - the host did not say
 * @param library        the library of templates the server goes into
 * @param javaHome       the Java the installer and later the server run on
 * @param eula           the text of the Minecraft EULA: the user opens it in the browser and accepts it themselves
 * @param javaDownload   the Java that is downloaded first because the machine has none that fits; null - the Java at
 *                       {@code javaHome} is already there. For a download {@code javaHome} is where it will be unpacked
 */
public record InstallPlan(LoaderType loader, Version minecraft, Version loaderVersion, URI installer,
                          long installerBytes, Path library, Path javaHome, int javaMajor, URI eula,
                          JavaDownload javaDownload) {

    /** With a Java that is already installed. */
    public InstallPlan(LoaderType loader, Version minecraft, Version loaderVersion, URI installer,
                       long installerBytes, Path library, Path javaHome, int javaMajor, URI eula) {
        this(loader, minecraft, loaderVersion, installer, installerBytes, library, javaHome, javaMajor, eula, null);
    }

    /** fabric-1.21.1-0.16.9 - the same naming the library uses. */
    public String folderName() {
        return (loader.name().toLowerCase(Locale.ROOT) + "-" + minecraft + "-" + loaderVersion)
                .replaceAll("[^A-Za-z0-9._-]", "_");
    }

    /** The folder of the future template. */
    public Path target() {
        return library.resolve(folderName());
    }

    public String host() {
        return installer.getHost();
    }

    /** «Fabric 0.16.9 для Minecraft 1.21.1». */
    public String title() {
        return loader.title() + " " + loaderVersion + " для Minecraft " + minecraft;
    }

    /** «2,4 МБ» or «размер не указан». */
    public String size() {
        if (installerBytes < 0) {
            return "размер не указан";
        }
        if (installerBytes < 1024 * 1024) {
            return Math.max(1, installerBytes / 1024) + " КБ";
        }
        return String.format(Locale.of("ru"), "%.1f МБ", installerBytes / (1024.0 * 1024.0));
    }

    /** What the dialog and the console show before the download starts. */
    public List<String> lines() {
        List<String> lines = new ArrayList<>(List.of(
                "Загрузчик: " + title(),
                "Установщик: " + installer + " (" + size() + ", хост " + host() + ", только https)",
                "Установщик официальный и запустится сам: он скачает серверный Minecraft и библиотеки "
                        + "загрузчика — обычно это ещё 100–300 МБ.",
                "Куда: " + target().toAbsolutePath()));
        if (javaDownload != null) {
            lines.add("Подходящей Java на этом компьютере нет, поэтому сначала будет скачана своя: "
                    + javaDownload.line());
        } else {
            lines.add("Сервер будет запускаться на Java " + javaMajor + " (" + javaHome.toAbsolutePath() + ")");
        }
        lines.add("Серверный jar Minecraft принадлежит Mojang: он остаётся только в вашей библиотеке шаблонов, "
                + "JarProbe его никуда не отправляет и никому не раздаёт.");
        lines.add("Лицензия Minecraft (EULA): " + eula + " — eula.txt будет создан только после вашего согласия.");
        return lines;
    }

    /** One line for the report: how the template that was used appeared. */
    public String describe() {
        return "Шаблон установлен автоматически по согласию пользователя: " + title() + ", установщик скачан с "
                + host() + ", сервер установлен в " + target().toAbsolutePath()
                + " и остаётся в библиотеке шаблонов"
                + (javaDownload == null ? "" : "; Java " + javaMajor + " (Eclipse Temurin) скачана с "
                + javaDownload.host() + " в " + javaDownload.target().toAbsolutePath());
    }
}
