package io.github.elarnn.jarprobe.staticanalysis.fixtures;

/** A fake "sensitive" path for testing SensitivePathRule through configuration. Not executed. */
public class FakeSensitivePaths {

    String tokensPath(String home) {
        return home + "\\jarprobe-fake-app\\Local Storage\\tokens.ldb";
    }

    String ordinaryPath() {
        return "config/settings.json";
    }
}
