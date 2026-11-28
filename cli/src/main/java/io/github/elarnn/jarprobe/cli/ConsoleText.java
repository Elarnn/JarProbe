/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli;

import java.nio.charset.Charset;
import java.nio.charset.CharsetEncoder;

/**
 * Fits the text to the console encoding. cp866 (the Windows console) has Cyrillic but no
 * em dash or ellipsis - Java would print "?" instead of them. We replace them with ASCII equivalents.
 */
final class ConsoleText {

    private ConsoleText() {
    }

    static String forCharset(String text, Charset charset) {
        CharsetEncoder encoder = charset.newEncoder();
        StringBuilder result = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (encoder.canEncode(c)) {
                result.append(c);
                continue;
            }
            switch (c) {
                case '—', '–' -> result.append('-');
                case '…' -> result.append("...");
                case '«', '»', '“', '”' -> result.append('"');
                default -> result.append('?');
            }
        }
        return result.toString();
    }
}
