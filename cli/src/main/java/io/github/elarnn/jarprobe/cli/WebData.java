/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli;

import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

final class WebData {
    record Reply(int status, String body) {}
    private static final HttpClient CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(6)).followRedirects(HttpClient.Redirect.NEVER).build();

    static Reply get(String url) throws IOException, InterruptedException {
        URI uri = URI.create(url);
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost()==null || uri.getUserInfo()!=null)
            throw new IOException("HTTPS required");
        return send(HttpRequest.newBuilder(uri).GET());
    }

    static Reply family(String family, String key) throws IOException, InterruptedException {
        if (!key.matches("[A-Za-z0-9._~-]{8,256}")) throw new IOException("Invalid Auth-Key format");
        return send(HttpRequest.newBuilder(URI.create("https://mb-api.abuse.ch/api/v1/"))
                .header("Auth-Key",key).header("Content-Type","application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString("query=get_siginfo&limit=250&signature="+family)));
    }

    private static Reply send(HttpRequest.Builder builder) throws IOException, InterruptedException {
        var request = builder.timeout(Duration.ofSeconds(15))
                .header("User-Agent","Elarnn-JarProbe/1.0 (github.com/Elarnn/JarProbe)").build();
        HttpResponse<java.io.InputStream> response;
        try {
            response = CLIENT.send(request, HttpResponse.BodyHandlers.ofInputStream());
        } catch (IOException failure) {
            throw new IOException("HTTPS · " + request.uri().getHost() + " · " + failure.getClass().getSimpleName(), failure);
        }
        try (var in = response.body()) {
            if (response.statusCode()!=200) return new Reply(response.statusCode(),"");
            byte[] data = in.readNBytes(4194305);
            if (data.length > 4194304) throw new IOException("Response too large");
            return new Reply(200,new String(data, StandardCharsets.UTF_8));
        }
    }
}
