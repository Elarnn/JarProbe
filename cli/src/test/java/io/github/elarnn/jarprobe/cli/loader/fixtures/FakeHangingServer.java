package io.github.elarnn.jarprobe.cli.loader.fixtures;

/** A server that does not read stdin and never finishes on its own - for testing forced stopping. */
public final class FakeHangingServer {

    private FakeHangingServer() {
    }

    public static void main(String[] args) throws InterruptedException {
        System.out.println("fake-hanging-server: ready");
        Thread.sleep(Long.MAX_VALUE);
    }
}
