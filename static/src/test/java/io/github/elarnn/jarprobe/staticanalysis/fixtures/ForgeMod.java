/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.staticanalysis.fixtures;

import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Main class of a fake Forge mod with a single event handler. Not executed. */
@Mod("examplemod")
public class ForgeMod {

    @SubscribeEvent
    public void onServerStarting(Object event) {
    }

    public void notAHandler() {
    }
}
