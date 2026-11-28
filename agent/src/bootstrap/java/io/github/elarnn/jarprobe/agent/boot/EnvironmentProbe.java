/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.agent.boot;

import java.util.Locale;
import java.util.Properties;

/**
 * Reads of the environment properties that analysis evasion looks at (stage 13): os.name, java.vm.name,
 * java.vm.vendor. Lives on the bootstrap classpath, so classes of the code under inspection (of any loader) can call it
 * after PropertyTransformer redirects their System.getProperty and Properties.getProperty calls here.
 *
 * Every read of a watched property is reported to Recorder. With "hide the virtual machine" enabled, the code under
 * inspection gets neutral values instead of the real ones, so a VM check does not stop it. The JDK itself always
 * sees the real values: only the call sites in the code under inspection are redirected.
 */
public final class EnvironmentProbe {

    static final String OS_NAME = "os.name";
    static final String VM_NAME = "java.vm.name";
    static final String VM_VENDOR = "java.vm.vendor";

    private static volatile boolean hideVm;

    private EnvironmentProbe() {
    }

    public static void setHideVm(boolean hide) {
        hideVm = hide;
    }

    public static boolean isHideVm() {
        return hideVm;
    }

    public static String getProperty(String key) {
        return observe(key, System.getProperty(key));
    }

    public static String getProperty(String key, String defaultValue) {
        return observe(key, System.getProperty(key, defaultValue));
    }

    /** Properties.getProperty on any object: only the system properties are watched. */
    public static String getProperty(Properties properties, String key) {
        String value = properties.getProperty(key);
        return properties == System.getProperties() ? observe(key, value) : value;
    }

    public static String getProperty(Properties properties, String key, String defaultValue) {
        String value = properties.getProperty(key, defaultValue);
        return properties == System.getProperties() ? observe(key, value) : value;
    }

    static boolean isWatched(String key) {
        return OS_NAME.equals(key) || VM_NAME.equals(key) || VM_VENDOR.equals(key);
    }

    /**
     * A value of an ordinary desktop JVM: the OS family is kept (code builds paths and picks libraries by it),
     * the JVM looks like the Oracle HotSpot build.
     */
    static String neutralValue(String key, String realValue) {
        return switch (key) {
            case OS_NAME -> {
                String os = realValue == null ? "" : realValue.toLowerCase(Locale.ROOT);
                yield os.contains("windows") ? "Windows 10" : os.contains("mac") ? "Mac OS X" : "Linux";
            }
            case VM_NAME -> "Java HotSpot(TM) 64-Bit Server VM";
            case VM_VENDOR -> "Oracle Corporation";
            default -> realValue;
        };
    }

    private static String observe(String key, String realValue) {
        if (!isWatched(key)) {
            return realValue;
        }
        String returned = hideVm ? neutralValue(key, realValue) : realValue;
        Recorder.onEnvironmentProperty(key, realValue, returned);
        return returned;
    }
}
