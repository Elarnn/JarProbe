/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli;

import io.github.elarnn.jarprobe.core.Lang;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.Pattern;

/** Only data is fetched. Published JAR indicators and user signatures have separate storage. */
public final class SignatureUpdates {
    private SignatureUpdates() {}
    static final String MAL = "https://www.malwation.com/blog/inside-silentnet-analysis-of-a-java-based-infostealer-with-blockchain-based-c2";
    static final String CP = "https://research.checkpoint.com/2025/minecraft-mod-malware-stargazers/";
    private static final Pattern MAL_ROW = Pattern.compile(
            "(?i)<tr>\\s*<td[^>]*><code>([a-f0-9]{64})</code></td>\\s*<td[^>]*><code>[^<>]{1,200}\\.jar</code></td>");
    private static final Pattern CP_ROW = Pattern.compile(
            "(?i)<tr>\\s*<td>stage [12] JAR</td>\\s*<td>([a-f0-9]{64})</td></tr>");
    static Path cache() {
        return Path.of(System.getProperty("user.home"),".jarprobe","updates.tsv");
    }

    public static boolean due() {
        try {
            return Files.getLastModifiedTime(cache()).toInstant().isBefore(Instant.now().minus(Duration.ofDays(1)));
        } catch (IOException e) { return true; }
    }

    private static void collect(Map<String,String> rows, Pattern pattern, String page, String family, String url)
            throws IOException {
        var matcher = pattern.matcher(page);
        int n = 0;
        while (matcher.find()) {
            String h = matcher.group(1).toLowerCase(Locale.ROOT);
            String old = rows.putIfAbsent(h, h+"\t"+family+"\t"+url);
            if (old != null && !old.split("\t")[1].equals(family)) throw new IOException("Conflicting signatures");
            n++;
        }
        if (n==0) throw new IOException("Missing JAR indicators: "+family);
    }

    private static String download(String url) throws IOException, InterruptedException {
        var response = WebData.get(url);
        if (response.status()!=200) throw new IOException("HTTP "+response.status());
        return response.body();
    }

    public static synchronized String refresh() throws IOException, InterruptedException {
        String feed = System.getProperty("jarprobe.feed","");
        String keyPath = System.getProperty("jarprobe.bazaarKeyFile","");
        if (!feed.isBlank()) install(cache(), download(feed));
        else {
            var rows = new TreeMap<String,String>();
            collect(rows, MAL_ROW, download(MAL), "SilentNet", MAL);
            collect(rows, CP_ROW, download(CP), "Stargazers Minecraft campaign", CP);
            if (!keyPath.isBlank()) {
                String key = Files.readString(Path.of(keyPath)).strip();
                for (String family : List.of("SilentNet","STRRAT","WeedHack","Fractureiser")) {
                    WebData.Reply reply = WebData.family(family,key);
                    if (reply.status()!=200) throw new IOException("MalwareBazaar HTTP "+reply.status());
                    collectFamily(rows,family,reply.body());
                }
                // API responses are rolling windows. Retain matches that have aged out.
                if (Files.exists(cache())) parse(Files.readString(cache())).forEach(rows::putIfAbsent);
            }
            install(cache(),String.join("\n",rows.values()));
        }
        return status();
    }

    static void collectFamily(Map<String,String> rows, String family, String response) throws IOException {
        var root = new com.fasterxml.jackson.databind.ObjectMapper().readTree(response);
        String status = root.path("query_status").asText();
        if (status.equals("no_results") || status.equals("signature_not_found")) return;
        if (!status.equals("ok") || !root.path("data").isArray()) throw new IOException("Invalid MalwareBazaar response");
        for (var item : root.path("data")) {
            if (!item.path("file_type").asText().equalsIgnoreCase("jar")
                    || !item.path("signature").asText().equalsIgnoreCase(family)) continue;
            String h = item.path("sha256_hash").asText().toLowerCase(Locale.ROOT);
            if (!h.matches("[a-f0-9]{64}")) throw new IOException("Invalid SHA-256");
            rows.putIfAbsent(h,h+"\t"+family+"\thttps://bazaar.abuse.ch/sample/"+h+"/");
        }
    }

    private static Map<String,String> parse(String text) throws IOException {
        Signatures.find(new BufferedReader(new StringReader(text)),"",false);
        var rows = new TreeMap<String,String>();
        for (String line : text.lines().toList()) {
            if (line.isBlank() || line.stripLeading().startsWith("#")) continue;
            String h = line.substring(0,64).toLowerCase(Locale.ROOT);
            String prev = rows.putIfAbsent(h,line);
            if (prev != null && !prev.split("\t")[1].equals(line.split("\t")[1]))
                throw new IOException("Conflicting signatures");
        }
        return rows;
    }

    static void install(Path file, String text) throws IOException {
        var rows = parse(text.replaceFirst("^\\uFEFF",""));
        if (rows.isEmpty()) throw new IOException("Empty update");
        Files.createDirectories(file.getParent());
        Path tmp = Files.createTempFile(file.getParent(),"signatures-",".tmp");
        try {
            Files.write(tmp,rows.values(),StandardCharsets.UTF_8);
            Files.move(tmp,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        } finally { Files.deleteIfExists(tmp); }
    }

    public static String status() throws IOException {
        Set<String> hashes = new HashSet<>();
        try (var stream = SignatureUpdates.class.getResourceAsStream("/jarprobe/signatures.tsv")) {
            if (stream == null) throw new IOException("Missing signatures");
            hashes.addAll(parse(new String(stream.readAllBytes(),StandardCharsets.UTF_8)).keySet());
        }
        Path local = Path.of(System.getProperty("jarprobe.signatures", cache().resolveSibling("signatures.tsv").toString()));
        for (Path path : List.of(local,cache())) if (Files.exists(path))
            hashes.addAll(parse(Files.readString(path).replaceFirst("^\\uFEFF","")).keySet());
        String date = Files.exists(cache()) ? DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
                .withZone(ZoneId.systemDefault()).format(Files.getLastModifiedTime(cache()).toInstant())
                : Lang.t("not checked","не проверялось");
        return Lang.t("Signatures · ","Сигнатуры · ")+hashes.size()+Lang.t("    Last sync · ","    Синхронизация · ")+date;
    }
}
