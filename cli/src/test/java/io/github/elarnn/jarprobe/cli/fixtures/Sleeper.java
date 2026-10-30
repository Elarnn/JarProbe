package io.github.elarnn.jarprobe.cli.fixtures;

/** A program that never finishes on its own - for testing the runner's timeout. */
public final class Sleeper {

    private Sleeper() {
    }

    public static void main(String[] args) throws InterruptedException {
        Thread.sleep(Long.MAX_VALUE);
    }
}
