package io.github.elarnn.jarprobe.cli.fixtures;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.List;

/**
 * A stand-in for the docker command in the tests of the sandbox: no real Docker, no network, nothing started.
 * The first argument is a folder of the test: what this "Docker" answers is set by files there, and every call is
 * written to calls.txt, one line per call with the arguments separated by " | ".
 *
 * daemon    - linux (the default), windows, down or denied
 * image-id  - the image is there, with this id; pull creates the file, unless pull-fails exists
 * events    - lines that `run` writes as the agent's journal into the mounted folder of events
 * run-hangs - `run` hangs like a jar that never ends; run-125 - Docker fails to create the container
 */
public final class FakeDocker {

    private FakeDocker() {
    }

    public static void main(String[] args) throws Exception {
        Path state = Path.of(args[0]);
        List<String> docker = Arrays.asList(args).subList(1, args.length);
        Files.writeString(state.resolve("calls.txt"), String.join(" | ", docker) + "\n", StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        switch (docker.get(0)) {
            case "version" -> version(state);
            case "image" -> {
                Path id = state.resolve("image-id");
                if (!Files.exists(id)) {
                    System.out.println("Error response from daemon: No such image");
                    System.exit(1);
                }
                System.out.println(Files.readString(id).strip());
            }
            case "pull" -> {
                System.out.println("21-jre: Pulling from library/eclipse-temurin");
                if (Files.exists(state.resolve("pull-fails"))) {
                    System.out.println("Error response from daemon: Get \"https://registry-1.docker.io/v2/\": timeout");
                    System.exit(1);
                }
                Files.writeString(state.resolve("image-id"), "sha256:0123456789abcdef0123456789abcdef");
                System.out.println("Status: Downloaded newer image");
            }
            case "run" -> run(state, docker);
            default -> {
                // kill, rm: nothing to do here, the call is already written down.
            }
        }
    }

    private static void version(Path state) throws Exception {
        Path file = state.resolve("daemon");
        String daemon = Files.exists(file) ? Files.readString(file).strip() : "linux";
        switch (daemon) {
            case "down" -> {
                System.out.println("Cannot connect to the Docker daemon at unix:///var/run/docker.sock. "
                        + "Is the docker daemon running?");
                System.exit(1);
            }
            case "denied" -> {
                System.out.println("permission denied while trying to connect to the Docker daemon socket at "
                        + "unix:///var/run/docker.sock");
                System.exit(1);
            }
            default -> System.out.println("27.3.1|" + daemon);
        }
    }

    private static void run(Path state, List<String> docker) throws Exception {
        if (Files.exists(state.resolve("run-125"))) {
            System.out.println("docker: Error response from daemon: invalid mount config");
            System.exit(125);
        }
        System.out.println("Picked up JAVA_TOOL_OPTIONS");
        for (int i = 0; i < docker.size() - 1; i++) {
            if (docker.get(i).equals("--mount") && docker.get(i + 1).endsWith(",dst=/sandbox/events")) {
                String mount = docker.get(i + 1);
                Path events = Path.of(mount.substring(mount.indexOf("src=") + 4, mount.indexOf(",dst=")));
                Path lines = state.resolve("events");
                if (Files.exists(lines)) {
                    Files.copy(lines, events.resolve("events.jsonl"));
                }
            }
        }
        if (Files.exists(state.resolve("run-hangs"))) {
            Thread.sleep(Long.MAX_VALUE);
        }
    }
}
