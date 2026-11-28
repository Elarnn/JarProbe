/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.staticanalysis;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * A tolerant reader of the class file constant pool. It is used when ASM refuses to parse a class:
 * deliberately corrupted bytecode is a trick against analyzers, and the strings inside such a class
 * (links, webhooks, paths) are exactly what we must not lose sight of.
 *
 * <p>The reader never throws. First it walks the pool by the header; if the header or an entry is broken,
 * it scans the whole file for Utf8-shaped entries and keeps whatever decodes into readable text.
 */
public final class ConstantPool {

    /** Java 1.1; anything below is not a class file header at all. */
    private static final int MIN_MAJOR_VERSION = 45;
    /** Far beyond any existing Java release: a larger number means the header is garbage. */
    private static final int MAX_MAJOR_VERSION = 200;
    private static final int MAX_STRINGS = 4000;
    /** Shorter salvaged pieces are noise: random bytes decode into two or three letters too often. */
    private static final int MIN_SALVAGED_LENGTH = 4;

    private final int majorVersion;
    private final boolean complete;
    private final List<String> strings;

    private ConstantPool(int majorVersion, boolean complete, List<String> strings) {
        this.majorVersion = majorVersion;
        this.complete = complete;
        this.strings = List.copyOf(strings);
    }

    public static ConstantPool read(byte[] content) {
        Set<String> strings = new LinkedHashSet<>();
        int majorVersion = 0;
        boolean complete = false;
        if (content.length >= 10 && isClassMagic(content)) {
            majorVersion = u2(content, 6);
            int count = u2(content, 8);
            if (majorVersion >= MIN_MAJOR_VERSION && majorVersion <= MAX_MAJOR_VERSION && count >= 1) {
                complete = walk(content, count, strings);
            }
        }
        if (!complete) {
            salvage(content, strings);
        }
        return new ConstantPool(majorVersion, complete, new ArrayList<>(strings));
    }

    /** Class file major version from the header, or 0 if there is no readable header. */
    public int majorVersion() {
        return majorVersion;
    }

    /** True if the whole pool was walked by the header: the file structure itself is intact. */
    public boolean complete() {
        return complete;
    }

    /** String constants in the order they were found, without duplicates. */
    public List<String> strings() {
        return strings;
    }

    /**
     * Walks the pool entry by entry. Returns false as soon as an entry does not fit the file or carries
     * an unknown tag - everything read up to that point stays in the collection.
     */
    private static boolean walk(byte[] content, int count, Set<String> strings) {
        int offset = 10;
        int index = 1;
        while (index < count) {
            if (offset >= content.length) {
                return false;
            }
            int tag = content[offset] & 0xFF;
            if (tag == 1) {
                if (offset + 3 > content.length) {
                    return false;
                }
                int length = u2(content, offset + 1);
                if (offset + 3 + length > content.length) {
                    return false;
                }
                String value = utf8(content, offset + 1, length);
                if (value == null) {
                    return false;
                }
                add(strings, value);
                offset += 3 + length;
                index++;
                continue;
            }
            int size = entrySize(tag);
            if (size == 0 || offset + size > content.length) {
                return false;
            }
            offset += size;
            // Long and Double take two pool slots - the JVM specification counts them that way.
            index += tag == 5 || tag == 6 ? 2 : 1;
        }
        return true;
    }

    /** Size of a pool entry with a fixed length, including the tag byte; 0 for an unknown tag. */
    private static int entrySize(int tag) {
        return switch (tag) {
            case 7, 8, 16, 19, 20 -> 3;
            case 15 -> 4;
            case 3, 4, 9, 10, 11, 12, 17, 18 -> 5;
            case 5, 6 -> 9;
            default -> 0;
        };
    }

    /**
     * The header or an entry is broken, so the pool cannot be walked. We look for the Utf8 shape
     * (tag 1, length, bytes) across the whole file and keep the pieces that decode into readable text.
     */
    private static void salvage(byte[] content, Set<String> strings) {
        for (int offset = 0; offset + 3 <= content.length && strings.size() < MAX_STRINGS; offset++) {
            if ((content[offset] & 0xFF) != 1) {
                continue;
            }
            int length = u2(content, offset + 1);
            if (length < MIN_SALVAGED_LENGTH || offset + 3 + length > content.length) {
                continue;
            }
            String value = utf8(content, offset + 1, length);
            if (value != null && isText(value)) {
                strings.add(value);
                // Nothing useful starts inside an entry we have just taken.
                offset += 2 + length;
            }
        }
    }

    private static void add(Set<String> strings, String value) {
        if (strings.size() < MAX_STRINGS) {
            strings.add(value);
        }
    }

    /**
     * Decodes a length-prefixed Utf8 entry. The pool uses modified UTF-8, exactly what DataInputStream.readUTF
     * reads, including the two length bytes we point at. Returns null if the bytes are not valid text.
     */
    private static String utf8(byte[] content, int offset, int length) {
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(content, offset, length + 2))) {
            return in.readUTF();
        } catch (IOException e) {
            return null;
        }
    }

    /** A salvaged piece counts as text only if a human could read it: no control characters. */
    private static boolean isText(String value) {
        for (int i = 0; i < value.length(); i++) {
            char character = value.charAt(i);
            if (character != '\t' && character != '\n' && character != '\r' && Character.isISOControl(character)) {
                return false;
            }
        }
        return true;
    }

    private static boolean isClassMagic(byte[] content) {
        return (content[0] & 0xFF) == 0xCA && (content[1] & 0xFF) == 0xFE
                && (content[2] & 0xFF) == 0xBA && (content[3] & 0xFF) == 0xBE;
    }

    private static int u2(byte[] content, int offset) {
        return ((content[offset] & 0xFF) << 8) | (content[offset + 1] & 0xFF);
    }
}
