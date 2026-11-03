package io.github.elarnn.jarprobe.staticanalysis.fixtures;

/** An ordinary use of system properties and a lone "xen" inside a word: AnalysisEvasionRule must stay silent. Not executed. */
public class PlainEnvironment {

    String home() {
        return System.getProperty("user.home");
    }

    String element() {
        // "xenon" is a chemical element, not a hypervisor; the word has no VM marker of its own.
        System.getProperty("os.name");
        return "xenon";
    }
}
