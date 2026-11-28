/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.staticanalysis.rules;

import io.github.elarnn.jarprobe.core.Category;
import io.github.elarnn.jarprobe.core.Finding;
import io.github.elarnn.jarprobe.core.Lang;
import io.github.elarnn.jarprobe.core.RiskLevel;
import io.github.elarnn.jarprobe.staticanalysis.ClassEntry;
import io.github.elarnn.jarprobe.staticanalysis.Findings;
import io.github.elarnn.jarprobe.staticanalysis.StaticRule;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Forge/NeoForge entry points, unlike Fabric, are not listed in the mod metadata (mods.toml
 * stores only id/version) but are determined by annotations in the bytecode: a class with @Mod is the mod's
 * main class, methods with @SubscribeEvent are handlers that the event bus will call itself, without an explicit
 * call from the mod code.
 */
public final class ForgeEntryPointRule implements StaticRule {

    private static final Set<String> MOD_CLASS = Set.of(
            "Lnet/minecraftforge/fml/common/Mod;",
            "Lnet/neoforged/fml/common/Mod;");
    private static final Set<String> EVENT_BUS_SUBSCRIBER_CLASS = Set.of(
            "Lnet/minecraftforge/fml/common/Mod$EventBusSubscriber;",
            "Lnet/neoforged/fml/common/Mod$EventBusSubscriber;");
    private static final Set<String> SUBSCRIBE_EVENT_METHOD = Set.of(
            "Lnet/minecraftforge/eventbus/api/SubscribeEvent;",
            "Lnet/neoforged/bus/api/SubscribeEvent;");

    @Override
    public List<Finding> checkClass(ClassEntry entry) {
        ClassNode classNode = entry.classNode();
        List<Finding> findings = new ArrayList<>();

        annotation(classNode.visibleAnnotations, MOD_CLASS).ifPresent(descriptor -> findings.add(
                Findings.inClass(Category.METADATA, RiskLevel.INFO, entry, null,
                        Lang.t("The main class of a Forge/NeoForge mod (@Mod) - the entry point on loading",
                                "Главный класс мода Forge/NeoForge (@Mod) — точка входа при загрузке"),
                        List.of("annotation=" + descriptor))));

        annotation(classNode.visibleAnnotations, EVENT_BUS_SUBSCRIBER_CLASS).ifPresent(descriptor -> findings.add(
                Findings.inClass(Category.METADATA, RiskLevel.INFO, entry, null,
                        Lang.t("The whole class is subscribed to the event bus (@Mod.EventBusSubscriber) -"
                                        + " its static handlers run when the class is loaded",
                                "Класс подписан на шину событий целиком (@Mod.EventBusSubscriber) —"
                                        + " его статические обработчики выполняются при загрузке класса"),
                        List.of("annotation=" + descriptor))));

        for (MethodNode method : classNode.methods) {
            annotation(method.visibleAnnotations, SUBSCRIBE_EVENT_METHOD).ifPresent(descriptor -> findings.add(
                    Findings.inClass(Category.METADATA, RiskLevel.INFO, entry, method,
                            Lang.t("An event handler method (@SubscribeEvent) - an entry point,"
                                            + " called by the event bus without an explicit call from the mod code",
                                    "Метод-обработчик события (@SubscribeEvent) — точка входа,"
                                            + " вызывается шиной событий без явного вызова из кода мода"),
                            List.of("annotation=" + descriptor))));
        }
        return findings;
    }

    private static Optional<String> annotation(List<AnnotationNode> annotations, Set<String> descriptors) {
        if (annotations == null) {
            return Optional.empty();
        }
        return annotations.stream().map(a -> a.desc).filter(descriptors::contains).findFirst();
    }
}
