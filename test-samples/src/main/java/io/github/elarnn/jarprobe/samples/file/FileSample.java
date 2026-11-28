/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.samples.file;

import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * A synthetic sample: creates a fake "accounts file" in a temp folder,
 * reads and writes it with different APIs (FileInputStream, RandomAccessFile, FileOutputStream, Files).
 * Does not touch the user's real files.
 */
public final class FileSample {

    private FileSample() {
    }

    public static void main(String[] args) throws IOException {
        Path dir = Files.createTempDirectory("jarprobe-file-sample");
        Path accountsFile = dir.resolve("accounts.json");
        Files.writeString(accountsFile, "{\"user\":\"fake-user\",\"token\":\"fake-token\"}");

        try (FileInputStream in = new FileInputStream(accountsFile.toFile())) {
            System.out.println("file-sample: FileInputStream read " + in.readAllBytes().length + " bytes");
        }

        try (RandomAccessFile file = new RandomAccessFile(accountsFile.toFile(), "r")) {
            System.out.println("file-sample: RandomAccessFile length " + file.length());
        }

        Path outputFile = dir.resolve("stolen.txt");
        try (FileOutputStream out = new FileOutputStream(outputFile.toFile())) {
            out.write("fake-exfiltrated-data".getBytes());
            System.out.println("file-sample: FileOutputStream wrote " + outputFile.getFileName());
        }

        System.out.println("file-sample: Files.readAllBytes read " + Files.readAllBytes(accountsFile).length + " bytes");
    }
}
