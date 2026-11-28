/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.staticanalysis.rules;

import io.github.elarnn.jarprobe.core.Finding;
import io.github.elarnn.jarprobe.staticanalysis.ResourceEntry;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FabricModRuleTest {

    @Test
    void environmentAndDependenciesAreShownInTheMetadata() {
        String json = "{\"schemaVersion\":1,\"id\":\"addon\",\"version\":\"1\",\"environment\":\"client\","
                + "\"depends\":{\"fabricloader\":\">=0.15\",\"meteor-client\":\"*\"}}";

        List<Finding> findings = new FabricModRule().checkResource(
                new ResourceEntry("mod.jar!/fabric.mod.json", "fabric.mod.json", json.getBytes(StandardCharsets.UTF_8)));

        assertEquals(1, findings.size());
        List<String> evidence = findings.get(0).evidence();
        assertTrue(evidence.contains("environment=client"), evidence.toString());
        assertTrue(evidence.contains("depends=fabricloader"), evidence.toString());
        assertTrue(evidence.contains("depends=meteor-client"), evidence.toString());
    }
}
