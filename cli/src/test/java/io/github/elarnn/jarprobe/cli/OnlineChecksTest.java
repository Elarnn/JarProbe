/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli;

import org.junit.jupiter.api.Test;
import java.io.IOException;
import static org.junit.jupiter.api.Assertions.*;

class OnlineChecksTest {
    private static final String HASH = "c".repeat(128);

    @Test void exactReleaseRequiresHashAndSize() throws Exception {
        var reply = new WebData.Reply(200,"""
                {"project_id":"Example","id":"v2","version_number":"1.0",
                "files":[{"size":12,"hashes":{"sha512":"%s"}}]}
                """.formatted(HASH));
        assertTrue(Modrinth.check(reply,HASH,12,false).evidence().contains("modrinth=MATCH"));
        assertTrue(Modrinth.check(reply,HASH,13,false).evidence().contains("modrinth=UNVERIFIED"));
        assertTrue(Modrinth.check(reply,"e".repeat(128),12,false).evidence().contains("modrinth=UNVERIFIED"));
    }

    @Test void notFoundAndUnavailableDiffer() throws Exception {
        var absent = new WebData.Reply(404,"");
        assertTrue(Modrinth.check(absent,HASH,12,false).evidence().contains("modrinth=UNKNOWN"));
        assertTrue(Modrinth.check(absent,HASH,12,true).evidence().contains("modrinth=UNKNOWN_WITH_INDICATORS"));
        assertTrue(Modrinth.check(new WebData.Reply(429,""),HASH,12,true).evidence().contains("modrinth=UNAVAILABLE"));
    }

    @Test void rejectUntrustedTransport() {
        assertThrows(IOException.class, () -> WebData.get("http://example.invalid/feed.tsv"));
        assertThrows(IOException.class, () -> WebData.get("file:///tmp/test.tsv"));
    }
}
