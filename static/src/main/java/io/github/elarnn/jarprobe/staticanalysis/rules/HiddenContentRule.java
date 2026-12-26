/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.staticanalysis.rules;

import io.github.elarnn.jarprobe.core.*;
import io.github.elarnn.jarprobe.staticanalysis.*;
import org.objectweb.asm.ClassReader;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Pattern;

/** Only report meaningful decoded content. Never expose the decoded credentials or URLs. */
public final class HiddenContentRule implements StaticRule {
    private static final Pattern HEX = Pattern.compile("[a-fA-F0-9]+");
    private static final Pattern BASE64 = Pattern.compile("[A-Za-z0-9+/_-]+={0,2}");
    private static final int LIMIT = 65536;
    record Match(String encoding, String type) {}

    static Match inspect(String value) {
        String encoding = "";
        for (int depth=0; depth<2; depth++) {
            if (value.length()<12 || value.length()>LIMIT) break;
            byte[] data;
            try {
                boolean hex = value.length()%2==0 && HEX.matcher(value).matches();
                if (hex) data = HexFormat.of().parseHex(value);
                else if (BASE64.matcher(value).matches()) {
                    data = (value.contains("_") || value.contains("-") ? Base64.getUrlDecoder()
                            : Base64.getDecoder()).decode(value);
                } else break;
                encoding += (depth==0 ? "" : "+") + (hex ? "hex" : "base64");
            } catch (IllegalArgumentException ex) { break; }
            if (isClass(data,0)) return new Match(encoding,"class");
            value = new String(data,StandardCharsets.UTF_8);
            if (value.length()>4096 || value.indexOf('\uFFFD')>=0) break;
            String plain = value;
            if (SensitivePathRule.DEFAULT_PATTERNS.stream().anyMatch(p -> p.pattern().matcher(plain).find()))
                return new Match(encoding,"sensitivePath");
            if (value.contains("/api/webhooks/") && value.startsWith("https://"))
                return new Match(encoding,"webhook");
        }
        return null;
    }

    private static boolean isClass(byte[] data,int at) {
        if (data.length-at<24 || data[at]!=(byte)0xca || data[at+1]!=(byte)0xfe ||
                data[at+2]!=(byte)0xba || data[at+3]!=(byte)0xbe || data[at+6]!=0 || (data[at+7]&255)<45)
            return false;
        try {
            var reader = new ClassReader(data,at,data.length-at);
            return reader.getClassName()!=null && !reader.getClassName().isBlank();
        } catch (RuntimeException invalid) { return false; }
    }

    @Override public List<Finding> checkClass(ClassEntry entry) {
        var out = new ArrayList<Finding>();
        var seen = new HashSet<String>();
        for (var c : ClassStrings.of(entry.classNode())) {
            String text = c.value();
            if (text.length()<12 || !seen.add(text)) continue;
            Match match = inspect(text);
            if (match == null) continue;
            boolean code = match.type.equals("class");
            out.add(Findings.inClass(Category.OBFUSCATION,code ? RiskLevel.HIGH : RiskLevel.MEDIUM,
                    entry,c.method(),code ? Lang.t("Encoded Java bytecode","Закодированный байткод Java")
                    : Lang.t("Encoded sensitive path or webhook","Закодированный чувствительный путь или вебхук"),
                    List.of("layers="+match.encoding,"decodedType="+match.type)));
        }
        return out;
    }

    @Override public List<Finding> checkResource(ResourceEntry entry) {
        byte[] bytes = entry.content();
        int candidates = 0;
        for (int at=1;at<Math.min(4096,bytes.length-23);at++) {
            if (bytes[at]!=(byte)0xca || bytes[at+1]!=(byte)0xfe || bytes[at+2]!=(byte)0xba || bytes[at+3]!=(byte)0xbe) continue;
            if (++candidates>8) break;
            if (isClass(bytes,at)) return List.of(Findings.inResource(Category.OBFUSCATION,RiskLevel.HIGH,entry,
                    Lang.t("Resource contains a prefixed Java class","Внутри ресурса найден Java-класс после префикса"),
                    List.of("decodedType=class","offset="+at)));
        }
        if (bytes.length>=32 && bytes.length<=LIMIT) {
            var match = inspect(new String(bytes,StandardCharsets.US_ASCII).strip());
            if (match!=null && match.type.equals("class")) return List.of(Findings.inResource(
                    Category.OBFUSCATION,RiskLevel.HIGH,entry,Lang.t("Resource contains encoded Java bytecode",
                            "Ресурс содержит закодированный байткод Java"),List.of("layers="+match.encoding,"decodedType=class")));
        }
        return List.of();
    }
}
