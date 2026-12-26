/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.staticanalysis.rules;

import io.github.elarnn.jarprobe.core.Category;
import io.github.elarnn.jarprobe.core.Finding;
import io.github.elarnn.jarprobe.core.Lang;
import io.github.elarnn.jarprobe.core.RiskLevel;
import io.github.elarnn.jarprobe.staticanalysis.ClassEntry;
import io.github.elarnn.jarprobe.staticanalysis.ClassStrings;
import io.github.elarnn.jarprobe.staticanalysis.ClassStrings.StringConstant;
import io.github.elarnn.jarprobe.staticanalysis.Findings;
import io.github.elarnn.jarprobe.staticanalysis.StaticRule;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Long base64 strings are a typical way to hide a class, a jar or an address in the code.
 * The string is decoded and the risk is raised by the content: a Java class, an archive or text with a link - HIGH.
 */
public final class Base64BlobRule implements StaticRule {

    private static final int MIN_LENGTH = 64;
    // Base64 of random/binary data has an entropy of ~5-6 bits per character, long class names and paths about 4.
    private static final double MIN_ENTROPY = 4.5;
    private static final int PREVIEW_LENGTH = 60;
    private static final Pattern ALPHABET = Pattern.compile("[A-Za-z0-9+/_-]+={0,2}");
    private static final Pattern URL = Pattern.compile("(?i)\\b(?:https?|ftp|wss?)://");

    @Override
    public List<Finding> checkClass(ClassEntry entry) {
        List<Finding> findings = new ArrayList<>();
        for (StringConstant constant : ClassStrings.of(entry.classNode())) {
            String value = constant.value();
            if (value.length() < MIN_LENGTH || !ALPHABET.matcher(value).matches() || entropy(value) < MIN_ENTROPY) {
                continue;
            }
            byte[] decoded = decode(value);
            if (decoded != null) {
                findings.add(finding(entry, constant, decoded));
            }
        }
        return findings;
    }

    private static Finding finding(ClassEntry entry, StringConstant constant, byte[] decoded) {
        String content;
        RiskLevel risk;
        String text = asText(decoded);
        if (startsWith(decoded, 0xCA, 0xFE, 0xBA, 0xBE)) {
            content = Lang.t("a Java class", "класс Java");
            risk = RiskLevel.HIGH;
        } else if (startsWith(decoded, 'P', 'K', 3, 4)) {
            content = Lang.t("a zip/jar archive", "zip/jar-архив");
            risk = RiskLevel.HIGH;
        } else if (text != null) {
            boolean hasUrl = URL.matcher(text).find();
            content = hasUrl ? Lang.t("text with a link", "текст со ссылкой") : Lang.t("text", "текст");
            risk = hasUrl ? RiskLevel.HIGH : RiskLevel.MEDIUM;
        } else {
            content = Lang.t("binary data", "двоичные данные");
            risk = RiskLevel.MEDIUM;
        }

        List<String> evidence = new ArrayList<>();
        evidence.add("length=" + constant.value().length());
        evidence.add("decodedBytes=" + decoded.length);
        if (constant.value().matches("(?i)[a-f0-9]{64}|[a-fA-F0-9]{96}|[a-fA-F0-9]{128}"))
            evidence.add("encoding=hexDigest");
        evidence.add("content=" + content);
        if (text != null) {
            evidence.add("preview=" + text.substring(0, Math.min(PREVIEW_LENGTH, text.length())));
        }
        if (constant.insn() != null) {
            Findings.addLine(evidence, constant.insn());
        }
        return Findings.inClass(Category.OBFUSCATION, risk, entry, constant.method(),
                Lang.t("A long base64 string (" + constant.value().length() + " characters), inside: " + content,
                        "Длинная base64-строка (" + constant.value().length() + " символов), внутри — " + content),
                evidence);
    }

    private static byte[] decode(String value) {
        boolean urlSafe = value.indexOf('-') >= 0 || value.indexOf('_') >= 0;
        try {
            return (urlSafe ? Base64.getUrlDecoder() : Base64.getDecoder()).decode(value);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** Decoded bytes as text, if it is valid UTF-8 with almost no control characters; otherwise null. */
    private static String asText(byte[] bytes) {
        String text;
        try {
            text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException e) {
            return null;
        }
        long control = text.chars().filter(c -> Character.isISOControl(c) && c != '\n' && c != '\r' && c != '\t').count();
        return control * 20 <= text.length() ? text.replaceAll("\\s+", " ") : null;
    }

    private static double entropy(String value) {
        int[] counts = new int[128];
        for (int i = 0; i < value.length(); i++) {
            counts[value.charAt(i)]++;
        }
        double entropy = 0;
        for (int count : counts) {
            if (count > 0) {
                double p = (double) count / value.length();
                entropy -= p * Math.log(p) / Math.log(2);
            }
        }
        return entropy;
    }

    private static boolean startsWith(byte[] bytes, int... magic) {
        if (bytes.length < magic.length) {
            return false;
        }
        for (int i = 0; i < magic.length; i++) {
            if ((bytes[i] & 0xFF) != magic[i]) {
                return false;
            }
        }
        return true;
    }
}
