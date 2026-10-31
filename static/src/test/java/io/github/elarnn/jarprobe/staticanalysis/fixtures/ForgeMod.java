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
