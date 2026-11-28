/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.core;

import java.util.List;

/**
 * Packages of well-known libraries and mods bundled inside a jar. Their classes produce most of the
 * findings in a big mod, and these findings are noise: a report where four hundred Kotlin lines hide
 * two lines of the mod's own code is useless.
 *
 * A name alone is not proof of anything: nothing stops malicious code from calling itself kotlin.internal.
 * That is why the list is only used to lower the risk of a capability by one step and to collapse quiet
 * findings into a group; findings of HIGH and above stay visible wherever they live.
 */
public final class Libraries {

    /**
     * @param prefix beginning of the binary class name, with the trailing dot
     * @param name   what to call it in the report
     */
    public record Library(String prefix, String name) {
    }

    public static final List<Library> DEFAULT = List.of(
            new Library("kotlin.", "Kotlin"),
            new Library("kotlinx.", "Kotlin (kotlinx)"),
            new Library("org.jetbrains.", "JetBrains"),
            new Library("javassist.", "Javassist"),
            new Library("org.javassist.", "Javassist"),
            new Library("org.spongepowered.", "Mixin (SpongePowered)"),
            new Library("baritone.", "Baritone"),
            new Library("xaero.", "Xaero"),
            new Library("org.objectweb.asm.", "ASM"),
            new Library("org.apache.logging.", "Log4j"),
            new Library("org.apache.commons.", "Apache Commons"),
            new Library("org.apache.", "Apache"),
            new Library("org.slf4j.", "SLF4J"),
            new Library("com.google.gson.", "Gson"),
            new Library("com.google.common.", "Guava"),
            new Library("com.fasterxml.jackson.", "Jackson"),
            new Library("io.netty.", "Netty"),
            new Library("okhttp3.", "OkHttp"),
            new Library("okio.", "Okio"),
            new Library("retrofit2.", "Retrofit"),
            new Library("scala.", "Scala"),
            new Library("groovy.", "Groovy"),
            new Library("org.codehaus.groovy.", "Groovy"),
            new Library("org.lwjgl.", "LWJGL"),
            new Library("org.joml.", "JOML"),
            new Library("org.yaml.snakeyaml.", "SnakeYAML"),
            new Library("org.bouncycastle.", "Bouncy Castle"),
            new Library("org.antlr.", "ANTLR"),
            new Library("net.fabricmc.", "Fabric"),
            new Library("net.minecraftforge.", "Forge"),
            new Library("net.neoforged.", "NeoForge"),
            new Library("com.mojang.", "Mojang"),
            new Library("net.minecraft.", "Minecraft"),
            new Library("com.llamalad7.mixinextras.", "MixinExtras"),
            new Library("com.sun.jna.", "JNA"),
            new Library("oshi.", "OSHI"),
            new Library("com.electronwill.nightconfig.", "NightConfig")
    );

    private Libraries() {
    }

    /** The library a class belongs to, or null if the class is nobody's but the jar's own. */
    public static Library of(String className, List<Library> libraries) {
        if (className == null) {
            return null;
        }
        Library best = null;
        for (Library library : libraries) {
            // The longest prefix wins: org.apache.commons. is Apache Commons, not just Apache.
            if (className.startsWith(library.prefix())
                    && (best == null || library.prefix().length() > best.prefix().length())) {
                best = library;
            }
        }
        return best;
    }

    public static Library of(String className) {
        return of(className, DEFAULT);
    }
}
