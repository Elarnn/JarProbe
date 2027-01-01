/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli.loader;

import io.github.elarnn.jarprobe.core.Lang;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * The library of server templates (stage 17b): a folder with one prepared server per subfolder, named like
 * &lt;loader&gt;-&lt;minecraft&gt;-&lt;loader version&gt; (fabric-1.20.1-0.15.11). The name is only a convention: the loader and
 * the versions are read from the contents of the subfolder (see {@link ServerTemplate}). For a mod the newest
 * template that fits its requirements is taken.
 */
public final class TemplateLibrary {

    /** Newest Minecraft first, then the newest loader; templates with unknown versions go last. */
    private static final Comparator<ServerTemplate.Info> NEWEST_FIRST = Comparator
            .comparing(ServerTemplate.Info::minecraft, Comparator.nullsFirst(Comparator.<Version>naturalOrder()))
            .thenComparing(ServerTemplate.Info::loaderVersion, Comparator.nullsFirst(Comparator.<Version>naturalOrder()))
            .reversed();

    /** The choice and why it was made, in the words of the report. */
    public record Choice(ServerTemplate.Info template, String reason) {
    }

    private TemplateLibrary() {
    }

    /** ~/.jarprobe/servers. */
    public static Path defaultDir() {
        return Path.of(System.getProperty("user.home"), ".jarprobe", "servers");
    }

    /** The prepared servers among the subfolders; anything else in the folder is ignored. */
    public static List<ServerTemplate.Info> list(Path library) throws IOException {
        if (library == null || !Files.isDirectory(library)) {
            return List.of();
        }
        List<ServerTemplate.Info> templates = new ArrayList<>();
        try (Stream<Path> children = Files.list(library)) {
            for (Path child : children.filter(Files::isDirectory)
                    .filter(p -> !p.getFileName().toString().startsWith(".jarprobe-install-")).sorted().toList()) {
                ServerTemplate.describe(child).ifPresent(templates::add);
            }
        }
        return templates;
    }

    /** Whether the template's loader and versions fit the mod; an unknown version on either side does not exclude it. */
    public static boolean fits(ServerTemplate.Info template, ModRequirements mod) {
        return template.loader() == mod.loader()
                && mod.minecraft().allows(template.minecraft())
                && mod.loaderVersion().allows(template.loaderVersion());
    }

    /** The newest fitting template of the library. */
    public static Optional<Choice> choose(Path library, List<ServerTemplate.Info> templates, ModRequirements mod) {
        List<ServerTemplate.Info> fitting = templates.stream()
                .filter(template -> fits(template, mod))
                .sorted(NEWEST_FIRST)
                .toList();
        if (fitting.isEmpty()) {
            return Optional.empty();
        }
        ServerTemplate.Info chosen = fitting.get(0);
        long sameLoader = templates.stream().filter(template -> template.loader() == mod.loader()).count();
        String reason = Lang.russian()
                ? "Из библиотеки " + library.toAbsolutePath() + " выбран шаблон «" + chosen.dir().getFileName()
                + "» — " + chosen.title() + ": " + requirements(mod) + "; подошло " + fitting.size() + " из "
                + sameLoader + " шаблонов " + mod.loader().title() + ", взят самый новый"
                : "The template \"" + chosen.dir().getFileName() + "\" was chosen from the library "
                + library.toAbsolutePath() + " - " + chosen.title() + ": " + requirements(mod) + "; " + fitting.size()
                + " of " + sameLoader + " " + mod.loader().title() + " templates fit, the newest was taken";
        return Optional.of(new Choice(chosen, reason));
    }

    /** «нужен Fabric для Minecraft ~1.20.1, в библиотеке шаблонов ... такого нет (есть: ...)». */
    public static String missing(Path library, List<ServerTemplate.Info> templates, ModRequirements mod) {
        StringBuilder text = new StringBuilder(Lang.t("Needed is ", "Нужен ")).append(needed(mod))
                .append(Lang.t(", the template library ", ", в библиотеке шаблонов ")).append(library.toAbsolutePath())
                .append(Lang.t(" has none", " такого нет"));
        if (!Files.isDirectory(library)) {
            text.append(Lang.t(" (the library folder does not exist)", " (папки библиотеки нет)"));
        } else if (templates.isEmpty()) {
            text.append(Lang.t(" (it has no prepared server at all)", " (в ней нет ни одного подготовленного сервера)"));
        } else {
            text.append(Lang.t(" (there are: ", " (есть: ")).append(String.join("; ", templates.stream()
                    .map(ServerTemplate.Info::title).toList())).append(')');
        }
        return text.append(Lang.t(". Download the server installer from the official site of ",
                        ". Скачайте установщик сервера с официального сайта ")).append(mod.loader().title())
                .append(Lang.t(", install the server into a library subfolder named ",
                        ", установите сервер в подпапку библиотеки вида ")).append(folderExample(mod))
                .append(Lang.t(" and accept eula.txt in it", " и примите в нём eula.txt")).toString();
    }

    /** «Fabric для Minecraft ~1.20.1 (Fabric Loader >=0.15)». */
    public static String needed(ModRequirements mod) {
        String text = mod.loader().title();
        if (mod.minecraft().declared()) {
            text += Lang.t(" for Minecraft ", " для Minecraft ") + mod.minecraft().describe();
        }
        if (mod.loaderVersion().declared()) {
            text += Lang.t(" (loader version ", " (версия загрузчика ") + mod.loaderVersion().describe() + ")";
        }
        return text;
    }

    /** What the mod declared, for the reason of the choice. */
    public static String requirements(ModRequirements mod) {
        String text = Lang.t("the mod requires Minecraft ", "мод требует Minecraft ") + mod.minecraft().describe()
                + Lang.t(", version ", ", версию ") + mod.loader().title() + " " + mod.loaderVersion().describe();
        if (mod.java().declared()) {
            text += ", Java " + mod.java().describe();
        }
        List<String> hints = mod.hints();
        if (!hints.isEmpty()) {
            text += Lang.t(" (hints, they do not affect the choice: ", " (подсказки, на выбор не влияют: ")
                    + String.join(", ", hints) + ")";
        }
        return text;
    }

    private static String folderExample(ModRequirements mod) {
        return mod.loader().name().toLowerCase(Locale.ROOT) + Lang.t("-<Minecraft version>-<loader version>", "-<версия Minecraft>-<версия загрузчика>");
    }
}
