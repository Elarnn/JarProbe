/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli.loader;

import io.github.elarnn.jarprobe.cli.loader.ModRequirements.Requirement;
import io.github.elarnn.jarprobe.core.Lang;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;

/** Only a prepared template is trusted. Never search the sample's siblings or download names from a mod. */
public record ServerDependencies(List<Path> additions, List<Path> replaced, List<String> unresolved,
                                 Requirement javaRequirement) {
    public static final String POOL = "jarprobe-deps";

    public static ServerDependencies resolve(ServerTemplate.Info template, ServerMod target) throws IOException {
        return resolve(template,target,false);
    }

    public static ServerDependencies resolve(ServerTemplate.Info template, ServerMod target, boolean client) throws IOException {
        var loaded = new LinkedHashMap<String,String>();
        var needed = new LinkedHashMap<String,Requirement>();
        var replaced = new ArrayList<Path>();
        var additions = new ArrayList<Path>();
        var issues = new ArrayList<String>();
        Requirement java = target.requirements().java();
        include(target, loaded, needed);
        for (var mod : read(template, "mods",client)) {
            if (!Collections.disjoint(mod.ids().keySet(), target.ids().keySet())) {
                replaced.add(mod.file().getFileName());
            } else if (!mod.clientOnly()) {
                include(mod, loaded, needed);
                java = java.and(mod.requirements().java());
            }
        }
        var pool = needed.isEmpty() ? List.<ServerMod>of() : read(template, POOL,client);
        // Each pass adds a previously absent ID. Recheck all constraints after adding transitive dependencies.
        var attempted = new HashSet<String>();
        while (additions.size() < 128) {
            String id = needed.keySet().stream().filter(key -> !loaded.containsKey(key) && !attempted.contains(key))
                    .findFirst().orElse(null);
            if (id == null) break;
            attempted.add(id);
            Requirement runtime = java;
            ServerMod best = pool.stream()
                    .filter(m -> (client || !m.clientOnly()) && TemplateLibrary.fits(template, m.requirements()))
                    .filter(m -> compatibleJava(template, runtime, m.requirements().java()))
                    .filter(m -> Collections.disjoint(m.ids().keySet(), loaded.keySet()))
                    .filter(m -> version(m, id) != null && accepts(needed.get(id), version(m, id)))
                    .max(Comparator.comparing(m -> Version.parse(version(m,id)).orElse(Version.of("0"))))
                    .orElse(null);
            if (best != null) {
                additions.add(best.file());
                include(best, loaded, needed);
                java = java.and(best.requirements().java());
            }
        }
        needed.forEach((id, req) -> {
            String version = loaded.get(id);
            if (version == null || !accepts(req, version)) {
                issues.add(id + " " + req.describe() + (version == null ? "" :
                        Lang.t(" (installed ", " (установлено ") + version + ")"));
            }
        });
        return new ServerDependencies(List.copyOf(additions), List.copyOf(replaced), List.copyOf(issues), java);
    }

    public ModRequirements withJavaRequirements(ModRequirements mod) {
        return new ModRequirements(mod.loader(), mod.minecraft(), mod.loaderVersion(), javaRequirement,
                mod.fileMinecraft(), mod.classJava());
    }

    private static boolean compatibleJava(ServerTemplate.Info template, Requirement current, Requirement candidate) {
        if (candidate.range() == null) return true;
        if (template.minecraft() == null) return candidate.allows(Version.of(String.valueOf(Runtime.version().feature())));
        int min = Math.max(17, JavaRuntimes.need(template.minecraft()).min());
        for (int major = min; major <= Math.max(32, Runtime.version().feature()); major++) {
            Version version = Version.of(String.valueOf(major));
            if (current.allows(version) && candidate.allows(version)) return true;
        }
        return false;
    }

    private static boolean accepts(Requirement req, String version) {
        if ("*".equals(req.text()) || !req.declared()) return true;
        if (req.range() == null) return req.text().equals(version);
        return Version.parse(version).map(req::allows).orElse(false);
    }

    private static String version(ServerMod mod, String id) {
        return mod.ids().getOrDefault(id, mod.bundled().get(id));
    }

    private static void include(ServerMod mod, Map<String,String> loaded, Map<String,Requirement> needed) {
        loaded.putAll(mod.ids());
        mod.bundled().forEach(loaded::putIfAbsent);
        mod.needs().forEach((id, range) -> needed.merge(id, range, Requirement::and));
    }

    private static List<ServerMod> read(ServerTemplate.Info template, String folder, boolean client) throws IOException {
        Path dir = template.dir().resolve(folder);
        if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) return List.of();
        var result = new ArrayList<ServerMod>();
        try (var files = Files.list(dir)) {
            for (var file : files.filter(f -> Files.isRegularFile(f, LinkOption.NOFOLLOW_LINKS))
                    .filter(f -> f.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar")).sorted().toList()) {
                try {
                    ServerMod.read(file,client).filter(m -> m.requirements().loader() == template.loader()).ifPresent(result::add);
                } catch (IOException | IllegalArgumentException ignored) {
                    // A broken candidate cannot provide a dependency.
                }
            }
        }
        return result;
    }

    public String summary(Path template) {
        var notes = new ArrayList<String>();
        if (!replaced.isEmpty()) notes.add(Lang.t("Replaced in copy ", "Заменены в копии ") + replaced);
        if (!additions.isEmpty()) notes.add(Lang.t("Added dependencies ", "Подключены зависимости ")
                + additions.stream().map(Path::getFileName).toList());
        if (!unresolved.isEmpty()) notes.add(Lang.t("Unresolved dependencies ", "Не удалось подобрать зависимости ")
                + String.join(", ", unresolved) + Lang.t(". Place trusted JARs in ", ". Положите проверенные JAR в ")
                + template.resolve(POOL).toAbsolutePath());
        return String.join(". ", notes);
    }
}
