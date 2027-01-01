/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli.loader.install;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The official sources replaced by a server on localhost: the tests of the automatic install (stage 17c) never go
 * to the real network and never download anybody's real files. The version lists and the "installers" here are
 * fakes made by the test itself.
 */
public final class FakeSource implements AutoCloseable {

    private final HttpServer server;
    private final Map<String, byte[]> files = new ConcurrentHashMap<>();
    private final Map<String, String> redirects = new ConcurrentHashMap<>();

    public FakeSource() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", this::handle);
        server.start();
    }

    /** The lists of a small world: Minecraft 1.21.1, 1.21, 1.20.4 and 1.16.5 with their loaders. */
    public void fillLists() {
        put("/mojang/version_manifest_v2.json", """
                {"latest": {"release": "1.21.1", "snapshot": "24w40a"},
                 "versions": [{"id": "24w40a", "type": "snapshot"},
                              {"id": "1.21.1", "type": "release"},
                              {"id": "1.21", "type": "release"},
                              {"id": "1.20.4", "type": "release"},
                              {"id": "1.16.5", "type": "release"}]}""");
        put("/fabric/game", """
                [{"version": "24w40a", "stable": false},
                 {"version": "1.21.1", "stable": true},
                 {"version": "1.20.4", "stable": true},
                 {"version": "1.16.5", "stable": true}]""");
        put("/fabric/loader", """
                [{"version": "0.17.0", "stable": false},
                 {"version": "0.16.9", "stable": true},
                 {"version": "0.15.11", "stable": true}]""");
        put("/fabric/installer", "[{\"url\": \"" + uri("/fabric/fabric-installer-1.0.1.jar")
                + "\", \"version\": \"1.0.1\", \"stable\": true}]");
        put("/maven/net/fabricmc/fabric-api/fabric-api/maven-metadata.xml", "<metadata/>");
        put("/forge/promotions_slim.json", """
                {"homepage": "https://files.minecraftforge.net/",
                 "promos": {"1.20.4-latest": "49.1.0", "1.20.4-recommended": "49.0.38", "1.21-latest": "51.0.33"}}""");
        put("/neoforge/maven-metadata.xml", """
                <?xml version="1.0" encoding="UTF-8"?>
                <metadata>
                  <groupId>net.neoforged</groupId>
                  <artifactId>neoforge</artifactId>
                  <versioning>
                    <versions>
                      <version>20.4.237</version>
                      <version>21.1.77</version>
                      <version>21.1.80-beta</version>
                    </versions>
                  </versioning>
                </metadata>""");
    }

    /** Where the lists and the mavens of this fake live; plain http on localhost, so https is not required. */
    public Sources sources() {
        return new Sources(uri("/mojang/version_manifest_v2.json"), uri("/fabric/game"), uri("/fabric/loader"),
                uri("/fabric/installer"), uri("/maven/").toString(),
                uri("/forge/promotions_slim.json"), uri("/forge/").toString(),
                uri("/neoforge/maven-metadata.xml"), uri("/neoforge/").toString(),
                URI.create("https://example.invalid/eula"),
                Set.of(InetAddress.getLoopbackAddress().getHostAddress()), false);
    }

    /** The same, with a fake Adoptium API under /adoptium/: «/adoptium/21/hotspot» answers with the list of builds. */
    public Sources sourcesWithJava() {
        Sources plain = sources();
        return new Sources(plain.minecraftVersions(), plain.fabricGame(), plain.fabricLoaders(),
                plain.fabricInstallers(), plain.fabricMaven(), plain.forgePromotions(), plain.forgeMaven(),
                plain.neoForgeVersions(),
                plain.neoForgeMaven(), plain.minecraftEula(), plain.hosts(), plain.requireHttps(),
                uri("/adoptium/").toString());
    }

    public URI uri(String path) {
        return URI.create("http://" + InetAddress.getLoopbackAddress().getHostAddress() + ":"
                + server.getAddress().getPort() + path);
    }

    public void put(String path, String text) {
        put(path, text.getBytes(StandardCharsets.UTF_8));
    }

    public void put(String path, byte[] bytes) {
        files.put(path, bytes);
    }

    /** Publishes the sha1 of a file the way the mavens do, next to it. */
    public void publishSha1(String path, String sha1) {
        put(path + ".sha1", sha1 + "  " + path.substring(path.lastIndexOf('/') + 1));
    }

    /** The address answers 302 to another one: a redirect must be checked like the first address. */
    public void redirect(String path, String to) {
        redirects.put(path, to);
    }

    @Override
    public void close() {
        server.stop(0);
    }

    private void handle(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        String to = redirects.get(path);
        if (to != null) {
            exchange.getResponseHeaders().put("Location", List.of(to));
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
            return;
        }
        byte[] body = files.get(path);
        if (body == null) {
            exchange.sendResponseHeaders(404, -1);
            exchange.close();
            return;
        }
        if (exchange.getRequestMethod().equals("HEAD")) {
            exchange.getResponseHeaders().put("Content-Length", List.of(String.valueOf(body.length)));
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
            return;
        }
        exchange.sendResponseHeaders(200, body.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
        }
    }
}
