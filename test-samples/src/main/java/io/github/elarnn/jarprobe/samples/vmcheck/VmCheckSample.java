/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.samples.vmcheck;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

/**
 * A synthetic "virtual machine check" sample: reads os.name, java.vm.name and java.vm.vendor, compares them with
 * a blacklist and exits quietly on a match. Without a match it only writes (and deletes) a fake file in the temp folder.
 */
public final class VmCheckSample {

    private static final List<String> BLACKLIST = List.of("vmware", "vbox", "virtualbox", "qemu", "xen", "parallels");

    private VmCheckSample() {
    }

    public static void main(String[] args) throws IOException {
        String[] properties = {
                System.getProperty("os.name"),
                System.getProperty("java.vm.name"),
                System.getProperty("java.vm.vendor")
        };
        for (String value : properties) {
            String lower = value == null ? "" : value.toLowerCase(Locale.ROOT);
            for (String word : BLACKLIST) {
                if (lower.contains(word)) {
                    System.out.println("vm-check-sample: virtual machine detected (" + word + "), exiting");
                    System.exit(0);
                }
            }
        }
        Path fake = Files.createTempFile("jarprobe-vmcheck-", ".txt");
        try {
            Files.write(fake, "fake data".getBytes(StandardCharsets.UTF_8));
            System.out.println("vm-check-sample: no virtual machine, wrote " + fake);
        } finally {
            Files.deleteIfExists(fake);
        }
    }
}
