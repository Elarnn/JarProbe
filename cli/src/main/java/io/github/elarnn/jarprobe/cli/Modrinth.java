/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.elarnn.jarprobe.core.*;
import java.io.IOException;
import java.util.List;
import static io.github.elarnn.jarprobe.core.Lang.t;

/** Match exact bytes to a published file. This is provenance evidence only. */
final class Modrinth {
    private static final ObjectMapper JSON = new ObjectMapper();
    private Modrinth() {}

    static Finding lookup(String hash, long size, boolean altered) throws InterruptedException {
        if (!hash.matches("[a-f0-9]{128}")) throw new IllegalArgumentException("Expected SHA-512");
        try {
            return check(WebData.get("https://api.modrinth.com/v2/version_file/"+hash+"?algorithm=sha512"),
                    hash,size,altered);
        } catch (IOException | RuntimeException ex) {
            return status("UNAVAILABLE",t("Service unavailable","Сервис недоступен"));
        }
    }

    static Finding check(WebData.Reply reply,String hash,long size,boolean altered) throws IOException {
        if (reply.status()==404) return altered
                ? status("UNKNOWN_WITH_INDICATORS",t("Unknown file with possible code injection",
                        "Неизвестный файл с признаками внедрения кода"))
                : status("UNKNOWN",t("No matching publication","Совпадений с публикациями нет"));
        if (reply.status()!=200) return status("UNAVAILABLE","HTTP "+reply.status());
        var root = JSON.readTree(reply.body());
        String id = root.path("project_id").asText("");
        String release = root.path("id").asText("");
        if (id.matches("[a-zA-Z0-9]{1,32}") && release.matches("[a-zA-Z0-9]{1,32}")) {
            for (var file : root.path("files")) {
                if (size == file.path("size").asLong(-1)
                        && hash.equalsIgnoreCase(file.path("hashes").path("sha512").asText())) {
                    String version = root.path("version_number").asText("").replaceAll("[\\p{Cntrl}]"," ");
                    if (version.length()>100) version = version.substring(0,100);
                    return new Finding(Source.STATIC,Category.METADATA,RiskLevel.INFO,null,null,
                            t("Modrinth · exact SHA-512 match · ","Modrinth · точное совпадение SHA-512 · ")+version,
                            List.of("modrinth=MATCH","project="+id,"versionId="+release,
                                    "url=https://modrinth.com/mod/"+id+"/version/"+release));
                }
            }
        }
        return status("UNVERIFIED",t("Response did not confirm the file","Ответ не подтвердил файл"));
    }

    static Finding status(String code,String text) {
        return new Finding(Source.STATIC,Category.METADATA,RiskLevel.INFO,null,null,"Modrinth · "+text,
                List.of("modrinth="+code));
    }
}
