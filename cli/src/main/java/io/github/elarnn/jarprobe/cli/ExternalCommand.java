package io.github.elarnn.jarprobe.cli;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/** A command of a tool JarProbe does not ship - docker, VBoxManage: run it and read what it says. */
final class ExternalCommand {

    /** @param code the exit code; -1 - the command did not answer in time and was stopped */
    record Result(int code, String output) {
    }

    private ExternalCommand() {
    }

    static Result run(List<String> command, List<String> args, Duration timeout)
            throws IOException, InterruptedException {
        return run(command, args, timeout, line -> { });
    }

    /** Output and errors together, line by line to lines as well; one that hangs is stopped after the timeout. */
    static Result run(List<String> command, List<String> args, Duration timeout, Consumer<String> lines)
            throws IOException, InterruptedException {
        List<String> full = new ArrayList<>(command);
        full.addAll(args);
        Process process = new ProcessBuilder(full).redirectErrorStream(true).start();
        process.getOutputStream().close();
        StringBuilder output = new StringBuilder();
        Thread reader = Thread.ofVirtual().start(() -> {
            try (BufferedReader in = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                for (String line = in.readLine(); line != null; line = in.readLine()) {
                    synchronized (output) {
                        output.append(line).append('\n');
                    }
                    if (!line.isBlank()) {
                        lines.accept(line.strip());
                    }
                }
            } catch (IOException e) {
                // The process ended or was stopped: what was read is enough.
            }
        });
        try {
            if (!process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
                process.destroyForcibly();
                reader.join(1000);
                synchronized (output) {
                    return new Result(-1, output + "\n(команда не ответила за " + timeout.toSeconds() + " с)");
                }
            }
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly();
            }
        }
        reader.join(5000);
        synchronized (output) {
            return new Result(process.exitValue(), output.toString());
        }
    }

    /** The last lines that say something, in one line: for a message to the user. */
    static String lastLines(String text, int count) {
        List<String> lines = text.lines().map(String::strip).filter(line -> !line.isEmpty()).toList();
        return String.join(" ", lines.subList(Math.max(0, lines.size() - count), lines.size()));
    }
}
