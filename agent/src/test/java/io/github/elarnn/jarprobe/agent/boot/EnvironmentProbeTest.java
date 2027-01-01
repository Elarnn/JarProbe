/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.agent.boot;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EnvironmentProbeTest {

    @Test
    void onlyEnvironmentPropertiesAreWatched() {
        assertTrue(EnvironmentProbe.isWatched("os.name"));
        assertTrue(EnvironmentProbe.isWatched("os.version"));
        assertTrue(EnvironmentProbe.isWatched("java.vm.name"));
        assertTrue(EnvironmentProbe.isWatched("java.vm.vendor"));
        assertFalse(EnvironmentProbe.isWatched("user.home"));
        assertFalse(EnvironmentProbe.isWatched("java.version"));
    }

    @Test
    void neutralValuesKeepTheOsFamilyAndDropVmMarkers() {
        assertEquals("Windows 10", EnvironmentProbe.neutralValue("os.name", "Windows on VirtualBox"));
        assertEquals("Linux", EnvironmentProbe.neutralValue("os.name", "Linux QEMU"));
        assertEquals("Mac OS X", EnvironmentProbe.neutralValue("os.name", "Mac OS X (Parallels)"));
        assertEquals("5.15.153.1-generic",
                EnvironmentProbe.neutralValue("os.version", "5.15.153.1-microsoft-standard-WSL2"));
        assertEquals("Java HotSpot(TM) 64-Bit Server VM", EnvironmentProbe.neutralValue("java.vm.name", "VirtualBox VM"));
        assertEquals("Oracle Corporation", EnvironmentProbe.neutralValue("java.vm.vendor", "VMware, Inc."));
    }

    @Test
    void onlyValuesWithVmMarkersAreReplaced() {
        assertTrue(EnvironmentProbe.revealsVm("os.name", "Linux QEMU"));
        assertTrue(EnvironmentProbe.revealsVm("java.vm.vendor", "VMware, Inc."));
        assertTrue(EnvironmentProbe.revealsVm("os.version", "4.19.0-xen"));
        assertTrue(EnvironmentProbe.revealsVm("os.version", "5.15.153.1-microsoft-standard-WSL2"));
        assertFalse(EnvironmentProbe.revealsVm("os.name", "Windows 11"));
        assertFalse(EnvironmentProbe.revealsVm("os.version", "6.8.0-45-generic"));
        assertFalse(EnvironmentProbe.revealsVm("java.vm.name", "OpenJDK 64-Bit Server VM"));
        assertFalse(EnvironmentProbe.revealsVm("java.vm.vendor", "Microsoft"), "обычная сборка Microsoft OpenJDK");
        assertFalse(EnvironmentProbe.revealsVm("os.name", null));
        assertNull(EnvironmentProbe.getProperty("jarprobe.no.such.property"));
        assertEquals(System.getProperty("java.vm.vendor"), EnvironmentProbe.getProperty("java.vm.vendor"));
    }

    @Test
    void tasklistIsRecognisedInAnyForm() {
        assertTrue(Recorder.isProcessListing(List.of("tasklist")));
        assertTrue(Recorder.isProcessListing(List.of("TASKLIST.EXE", "/fo", "csv")));
        assertTrue(Recorder.isProcessListing(List.of("C:\\Windows\\System32\\tasklist.exe")));
        assertTrue(Recorder.isProcessListing(List.of("cmd", "/c", "tasklist /fo csv | findstr wireshark")));
        assertFalse(Recorder.isProcessListing(List.of("java", "-version")));
        assertFalse(Recorder.isProcessListing(List.of("notepad", "tasklist-notes.txt")));
    }
}
