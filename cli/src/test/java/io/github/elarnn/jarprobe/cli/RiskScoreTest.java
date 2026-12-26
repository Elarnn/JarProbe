/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli;

import io.github.elarnn.jarprobe.core.*;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RiskScoreTest {
    @Test void boundaries() {
        for (int i=0;i<=100;i++) assertEquals(i<15?0:i<35?1:i<60?2:i<85?3:4,RiskScore.of(i).band().ordinal());
        assertThrows(IllegalArgumentException.class, () -> RiskScore.of(101));
    }
    @Test void repeatedSignalsAndCoverage() {
        var f = new Finding(Source.STATIC,Category.PROCESS,RiskLevel.HIGH,"example","load","entry",
                List.of("hypothesis=INFECTED_MOD"));
        assertEquals(78,RiskScore.evaluate(List.of(),List.of(f,f,f),List.of(),false).points());
        assertEquals(15,RiskScore.evaluate(List.of(),List.of(),List.of(),true).points());
    }
}
