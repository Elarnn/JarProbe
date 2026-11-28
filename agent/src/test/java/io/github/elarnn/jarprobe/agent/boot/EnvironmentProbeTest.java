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
import static org.junit.jupiter.api.Assertions.assertTrue;

class EnvironmentProbeTest {

    @Test
    void onlyEnvironmentPropertiesAreWatched() {
        assertTrue(EnvironmentProbe.isWatched("os.name"));
        assertTrue(EnvironmentProbe.isWatched("java.vm.name"));
        assertTrue(EnvironmentProbe.isWatched("java.vm.vendor"));
        assertFalse(EnvironmentProbe.isWatched("user.home"));
        assertFalse(EnvironmentProbe.isWatched("java.version"));
    }

    @Test
    void neutralValuesKeepTheOsFamilyAndDropVmMarkers() {
        assertEquals("Windows 10", EnvironmentProbe.neutralValue("os.name", "Windows 11"));
        assertEquals("Linux", EnvironmentProbe.neutralValue("os.name", "Linux QEMU"));
        assertEquals("Mac OS X", EnvironmentProbe.neutralValue("os.name", "Mac OS X"));
        assertEquals("Linux", EnvironmentProbe.neutralValue("os.name", null));
        assertEquals("Java HotSpot(TM) 64-Bit Server VM", EnvironmentProbe.neutralValue("java.vm.name", "VirtualBox VM"));
        assertEquals("Oracle Corporation", EnvironmentProbe.neutralValue("java.vm.vendor", "VMware, Inc."));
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
