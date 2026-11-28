/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli.loader.install;

import io.github.elarnn.jarprobe.core.Lang;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Optional;
import java.util.function.LongConsumer;
import java.util.regex.Pattern;

/**
 * The only place in JarProbe that downloads something (stage 17c). Every address - the first one and every redirect
 * after it - is checked against {@link Sources}: a different host or a different scheme is refused, so a redirect
 * cannot take the download somewhere else.
 *
 * Redirects are followed by hand for exactly that reason: {@link HttpClient} would follow them without asking.
 */
final class Downloads {

    /** The file is not there (404/410): for a constructed address that simply means "no such version". */
    static final class Missing extends FileNotFoundException {

        Missing(String message) {
            super(message);
        }
    }

    private static final Duration CONNECT = Duration.ofSeconds(20);
    private static final Duration REQUEST = Duration.ofSeconds(60);
    private static final int MAX_REDIRECTS = 5;
    /** A version list of a few megabytes is already far more than any of these lists ever is. */
    private static final long MAX_TEXT = 16L * 1024 * 1024;
    /** An official installer is a couple of megabytes; a quarter of a gigabyte is not one. */
    private static final long MAX_FILE = 256L * 1024 * 1024;
    private static final Pattern SHA1 = Pattern.compile("\\b([0-9a-fA-F]{40})\\b");

    private final Sources sources;
    private HttpClient client;

    Downloads(Sources sources) {
        this.sources = sources;
    }

    /** A version list as text. */
    String text(URI uri) throws IOException, InterruptedException {
        HttpResponse<InputStream> response = send(uri, "GET");
        try (InputStream in = response.body()) {
            byte[] bytes = in.readNBytes((int) MAX_TEXT);
            if (bytes.length >= MAX_TEXT) {
                throw new IOException(Lang.t("The version list at " + uri + " is implausibly large",
                        "Список версий по адресу " + uri + " неправдоподобно большой"));
            }
            return new String(bytes, StandardCharsets.UTF_8);
        }
    }

    /**
     * The size of the file without downloading it.
     *
     * @return the size in bytes; -1 - the server did not say
     * @throws Missing there is no such file
     */
    long size(URI uri) throws IOException, InterruptedException {
        HttpResponse<InputStream> response = send(uri, "HEAD");
        close(response);
        return response.headers().firstValueAsLong("content-length").orElse(-1);
    }

    /**
     * The sha1 published next to the file (.sha1 on all three mavens).
     *
     * @return empty - this host publishes none for this file; then there is nothing to compare with
     */
    Optional<String> publishedSha1(URI file) throws IOException, InterruptedException {
        try {
            var matcher = SHA1.matcher(text(URI.create(file + ".sha1")));
            return matcher.find() ? Optional.of(matcher.group(1).toLowerCase(Locale.ROOT)) : Optional.empty();
        } catch (Missing e) {
            return Optional.empty();
        }
    }

    /**
     * Downloads the file and returns its sha1. Interrupting the thread (the cancelled scan) stops the download at
     * once, and the caller deletes what was written.
     *
     * @param progress how many bytes are already written, called as they arrive
     */
    String download(URI uri, Path target, LongConsumer progress) throws IOException, InterruptedException {
        return download(uri, target, progress, "SHA-1");
    }

    /** The same, with the sha256 that the Adoptium API publishes for its archives. */
    String downloadSha256(URI uri, Path target, LongConsumer progress) throws IOException, InterruptedException {
        return download(uri, target, progress, "SHA-256");
    }

    private String download(URI uri, Path target, LongConsumer progress, String algorithm)
            throws IOException, InterruptedException {
        HttpResponse<InputStream> response = send(uri, "GET");
        MessageDigest sha1 = digest(algorithm);
        long total = 0;
        try (InputStream in = response.body(); OutputStream out = Files.newOutputStream(target)) {
            byte[] buffer = new byte[64 * 1024];
            for (int read = in.read(buffer); read > 0; read = in.read(buffer)) {
                if (Thread.interrupted()) {
                    throw new InterruptedException(Lang.t("the download of " + uri + " was interrupted", "скачивание " + uri + " прервано"));
                }
                out.write(buffer, 0, read);
                sha1.update(buffer, 0, read);
                total += read;
                if (total > MAX_FILE) {
                    throw new IOException(Lang.t("The file " + uri + " is larger than " + MAX_FILE / (1024 * 1024)
                            + " MB: a server installer does not weigh that much", "Файл " + uri + " больше "
                            + MAX_FILE / (1024 * 1024) + " МБ: установщик сервера столько не весит"));
                }
                progress.accept(total);
            }
        }
        return HexFormat.of().formatHex(sha1.digest());
    }

    /** A checksum the API published (any algorithm) must match what was downloaded. */
    void verifyHash(URI uri, String actual, String expected) throws IOException {
        if (!expected.equalsIgnoreCase(actual)) {
            throw new IOException(Lang.t("The downloaded file " + uri + " does not match the published checksum "
                    + "(expected " + expected + ", got " + actual + "): the install is cancelled",
                    "Скачанный файл " + uri + " не совпал с опубликованной контрольной суммой (ожидалась "
                    + expected + ", получилась " + actual + "): установка отменена"));
        }
    }

    /** The hash the host publishes must match what was downloaded; where none is published there is nothing to check. */
    void verify(URI uri, String sha1, Optional<String> published) throws IOException {
        if (published.isPresent() && !published.get().equalsIgnoreCase(sha1)) {
            throw new IOException(Lang.t("The downloaded file " + uri + " does not match the published sha1 "
                    + "(expected " + published.get() + ", got " + sha1 + "): the install is cancelled",
                    "Скачанный файл " + uri + " не совпал с опубликованным sha1 (ожидался "
                    + published.get() + ", получился " + sha1 + "): установка отменена"));
        }
    }

    private HttpResponse<InputStream> send(URI uri, String method) throws IOException, InterruptedException {
        URI current = uri;
        for (int hop = 0; ; hop++) {
            if (!sources.allows(current)) {
                throw new IOException(Lang.t("The address " + current + " is not in JarProbe's list of official "
                        + "sources (", "Адрес " + current + " не входит в список официальных источников JarProbe (")
                        + sources.hostList() + (sources.requireHttps() ? Lang.t(", https only", ", только https") : "")
                        + Lang.t("): the download is cancelled", "): скачивание отменено"));
            }
            HttpRequest request = HttpRequest.newBuilder(current)
                    .timeout(REQUEST)
                    .header("User-Agent", "JarProbe")
                    .method(method, HttpRequest.BodyPublishers.noBody())
                    .build();
            HttpResponse<InputStream> response = client().send(request, HttpResponse.BodyHandlers.ofInputStream());
            int code = response.statusCode();
            if (code == 404 || code == 410) {
                close(response);
                throw new Missing(Lang.t("There is no file at ", "По адресу ") + current + Lang.t(" (", " файла нет (") + code + ")");
            }
            if (code >= 300 && code < 400) {
                close(response);
                if (hop >= MAX_REDIRECTS) {
                    throw new IOException(Lang.t("Too many redirects for ", "Слишком много перенаправлений для ") + uri);
                }
                String location = response.headers().firstValue("location").orElse(null);
                if (location == null) {
                    throw new IOException(Lang.t("A redirect without an address for ", "Перенаправление без адреса для ") + current);
                }
                // The new address goes through the same check on the next turn of the loop.
                current = current.resolve(location);
                continue;
            }
            if (code != 200) {
                close(response);
                throw new IOException(Lang.t("The address " + current + " answered ", "Адрес " + current + " ответил ") + code);
            }
            return response;
        }
    }

    private static void close(HttpResponse<InputStream> response) {
        try {
            response.body().close();
        } catch (IOException e) {
            // Nothing was read from it anyway.
        }
    }

    private HttpClient client() {
        if (client == null) {
            client = HttpClient.newBuilder()
                    .followRedirects(HttpClient.Redirect.NEVER)
                    .connectTimeout(CONNECT)
                    .build();
        }
        return client;
    }

    private static MessageDigest digest(String algorithm) {
        try {
            return MessageDigest.getInstance(algorithm);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Every JVM has " + algorithm, e);
        }
    }
}
