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
import java.util.regex.Pattern;

/**
 * Reads of the environment properties that analysis evasion looks at (stage 13): os.name, os.version, java.vm.name,
 * java.vm.vendor. Lives on the bootstrap classpath, so classes of the code under inspection (of any loader) can call it
 * after PropertyTransformer redirects their System.getProperty and Properties.getProperty calls here.
 *
 * A value that gives away a virtual machine is replaced with an ordinary one, so a check of these properties does not
 * stop the code under inspection; any other value is returned as it is. Nothing else about the machine is hidden. The
 * JDK itself always sees the real values: only the call sites in the code under inspection are redirected.
 */
public final class EnvironmentProbe {

    static final String OS_NAME = "os.name";
    static final String OS_VERSION = "os.version";
    static final String VM_NAME = "java.vm.name";
    static final String VM_VENDOR = "java.vm.vendor";

    private static final Pattern VM_MARKER = Pattern.compile(
            "virtualbox|vbox|vmware|qemu|kvm|parallels|hyper-v|bochs|(?<![a-z])xen(?![a-z])", Pattern.CASE_INSENSITIVE);
    /** The kernel of WSL. Only for os.version: Microsoft is also the vendor of an ordinary OpenJDK build. */
    private static final Pattern WSL_MARKER = Pattern.compile("microsoft|wsl", Pattern.CASE_INSENSITIVE);

    private EnvironmentProbe() {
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
        return OS_NAME.equals(key) || OS_VERSION.equals(key) || VM_NAME.equals(key) || VM_VENDOR.equals(key);
    }

    static boolean revealsVm(String key, String value) {
        return value != null && (VM_MARKER.matcher(value).find()
                || OS_VERSION.equals(key) && WSL_MARKER.matcher(value).find());
    }

    /**
     * A value of an ordinary desktop JVM: the OS family is kept (code builds paths and picks libraries by it),
     * the JVM looks like the Oracle HotSpot build.
     */
    static String neutralValue(String key, String realValue) {
        return switch (key) {
            case OS_NAME -> {
                String os = realValue.toLowerCase(Locale.ROOT);
                yield os.contains("windows") ? "Windows 10" : os.contains("mac") ? "Mac OS X" : "Linux";
            }
            case OS_VERSION -> realValue.split("-", 2)[0] + "-generic";
            case VM_NAME -> "Java HotSpot(TM) 64-Bit Server VM";
            case VM_VENDOR -> "Oracle Corporation";
            default -> realValue;
        };
    }

    private static String observe(String key, String realValue) {
        if (!isWatched(key)) {
            return realValue;
        }
        boolean reveals = revealsVm(key, realValue);
        String returned = reveals ? neutralValue(key, realValue) : realValue;
        // Ordinary libraries read the OS version all the time: it is worth a line only when it names a virtual machine.
        if (reveals || !OS_VERSION.equals(key)) {
            Recorder.onEnvironmentProperty(key, realValue, returned);
        }
        return returned;
    }
}
