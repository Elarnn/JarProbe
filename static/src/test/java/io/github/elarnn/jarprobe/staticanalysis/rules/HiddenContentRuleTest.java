/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.staticanalysis.rules;

import io.github.elarnn.jarprobe.staticanalysis.ResourceEntry;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class HiddenContentRuleTest {
    @Test void nestedEncoding() {
        String value = HexFormat.of().formatHex(Base64.getEncoder().encode("launcher_accounts.json".getBytes()));
        assertEquals(new HiddenContentRule.Match("hex+base64","sensitivePath"),HiddenContentRule.inspect(value));
        assertNull(HiddenContentRule.inspect("a".repeat(64)));
        assertNull(HiddenContentRule.inspect(Base64.getEncoder().encodeToString("ordinary resource text".getBytes())));
    }

    @Test void classHeaderRequiresStructure() throws Exception {
        byte[] bytes;
        try (var in = getClass().getResourceAsStream("HiddenContentRuleTest.class")) { bytes = in.readAllBytes(); }
        byte[] data = new byte[bytes.length+5];
        System.arraycopy(bytes,0,data,5,bytes.length);
        var rule = new HiddenContentRule();
        var entry = new ResourceEntry("x!/asset","asset",data);
        assertTrue(rule.checkResource(entry).getFirst().evidence().contains("offset=5"));
        assertTrue(rule.checkResource(new ResourceEntry("x!/asset","asset",Arrays.copyOf(data,22))).isEmpty());
        assertEquals("class",HiddenContentRule.inspect(Base64.getEncoder().encodeToString(bytes)).type());
    }
}
