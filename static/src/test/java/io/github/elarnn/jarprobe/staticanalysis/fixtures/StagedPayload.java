/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.staticanalysis.fixtures;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

/**
 * A fixture for StagedPayloadRule: the address of the "next stage" is hidden in base64 and only unfolds
 * in the code. All addresses are fake and point at localhost; the fixture is never executed.
 */
public class StagedPayload {

    // base64 of "http://localhost:8080/jarprobe-fake-stage"
    private static final String ENCODED = "aHR0cDovL2xvY2FsaG9zdDo4MDgwL2phcnByb2JlLWZha2Utc3RhZ2U=";

    byte[] hiddenAddress() throws IOException {
        String address = new String(Base64.getDecoder().decode(ENCODED), StandardCharsets.UTF_8);
        try (InputStream in = URI.create(address).toURL().openStream()) {
            return in.readAllBytes();
        }
    }

    byte[] hiddenAddressPiece() throws IOException {
        String host = new String(Base64.getDecoder().decode("bG9jYWxob3N0"), StandardCharsets.UTF_8);
        try (InputStream in = URI.create("http://" + host + ":8080/jarprobe-fake-stage").toURL().openStream()) {
            return in.readAllBytes();
        }
    }

    byte[] decodeAndDownloadSeparately() throws IOException {
        byte[] payload = Base64.getDecoder().decode("amFycHJvYmUtZmFrZS1wYXlsb2Fk");
        try (InputStream in = URI.create("http://localhost:8080/jarprobe-fake-plain").toURL().openStream()) {
            return in.readAllBytes().length > payload.length ? payload : in.readAllBytes();
        }
    }

    String ordinaryDownload() throws IOException {
        URL url = URI.create("http://localhost:8080/jarprobe-fake-plain").toURL();
        try (InputStream in = url.openStream()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    String decodeWithoutNetwork() {
        return new String(Base64.getDecoder().decode(ENCODED), StandardCharsets.UTF_8);
    }
}
