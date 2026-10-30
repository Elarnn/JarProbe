package io.github.elarnn.jarprobe.staticanalysis.fixtures;

import java.io.IOException;

/** A dangerous API through a method reference - compiled to invokedynamic, not a direct call. Not executed. */
public class MethodReferences {

    interface Command {
        Process run(String[] command) throws IOException;
    }

    Command launcher() {
        return Runtime.getRuntime()::exec;
    }
}
