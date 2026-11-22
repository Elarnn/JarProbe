package io.github.elarnn.jarprobe.cli.fixtures;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * A stand-in for VBoxManage in the tests of the VirtualBox sandbox: no real VirtualBox, no machine, no guest, the jar
 * itself is never started. The first argument is a folder of the test: what this "VirtualBox" answers is set by files
 * there, and every call is written to calls.txt, one line per call with the arguments separated by " | ".
 *
 * vm-NAME.txt   - a registered machine: the lines of showvminfo --machinereadable; clonevm writes the clone's file
 * version       - what --version prints (7.1.4r165100 by default)
 * password      - the password of the guest user (empty by default); a wrong --passwordfile is refused
 * not-ready     - how many calls into the guest fail before Guest Additions answer
 * events        - lines the "jar" writes as the agent's journal; dump.class - a class it leaves in the dumps folder
 * clone-fails, start-fails (no VT-x), modifyvm-fails, nic-sticks (nic1 stays nat), unregister-fails,
 * saved-snapshot (the clone comes in the saved state), no-java, java-version, run-hangs (until the --timeout of run)
 *
 * The file system of the guest is the folder guest/: C:\Users\x becomes guest/C/Users/x, /home/x - guest/home/x.
 */
public final class FakeVBoxManage {

    private FakeVBoxManage() {
    }

    public static void main(String[] args) throws Exception {
        Path state = Path.of(args[0]);
        List<String> vbox = Arrays.asList(args).subList(1, args.length);
        Files.writeString(state.resolve("calls.txt"), String.join(" | ", vbox) + "\n", StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        switch (vbox.get(0)) {
            case "--version" -> {
                Path version = state.resolve("version");
                System.out.println(Files.exists(version) ? Files.readString(version).strip() : "7.1.4r165100");
            }
            case "showvminfo" -> {
                Map<String, String> vm = machine(state, vbox.get(1));
                vm.forEach((key, value) -> System.out.println(key + "=" + value));
            }
            case "clonevm" -> cloneVm(state, vbox);
            case "discardstate" -> change(state, vbox.get(1), vm -> vm.put("VMState", "\"poweroff\""));
            case "modifyvm" -> modifyVm(state, vbox);
            case "sharedfolder" -> change(state, vbox.get(2), vm -> {
                String name = "\"" + value(vbox, "--name") + "\"";
                vm.entrySet().removeIf(entry -> entry.getKey().startsWith("SharedFolderNameMachineMapping")
                        && entry.getValue().equals(name));
            });
            case "startvm" -> {
                if (Files.exists(state.resolve("start-fails"))) {
                    fail("VBoxManage: error: VT-x is not available (VERR_VMX_NO_VMX)");
                }
                change(state, vbox.get(1), vm -> vm.put("VMState", "\"running\""));
            }
            case "controlvm" -> change(state, vbox.get(1), vm -> vm.put("VMState", "\"poweroff\""));
            case "unregistervm" -> {
                if (Files.exists(state.resolve("unregister-fails"))) {
                    fail("VBoxManage: error: Cannot unregister the machine because it is locked");
                }
                machine(state, vbox.get(1));
                Files.delete(state.resolve("vm-" + vbox.get(1) + ".txt"));
            }
            case "guestcontrol" -> guestControl(state, vbox);
            default -> fail("VBoxManage: error: Unknown command " + vbox.get(0));
        }
    }

    private static void cloneVm(Path state, List<String> vbox) throws IOException {
        if (Files.exists(state.resolve("clone-fails"))) {
            fail("VBoxManage: error: Could not create the clone medium");
        }
        Map<String, String> source = machine(state, vbox.get(1));
        String snapshot = "\"" + value(vbox, "--snapshot") + "\"";
        if (source.entrySet().stream().noneMatch(entry -> entry.getKey().startsWith("SnapshotName")
                && entry.getValue().equals(snapshot))) {
            fail("VBoxManage: error: Could not find a snapshot named " + snapshot);
        }
        String name = value(vbox, "--name");
        Map<String, String> clone = new LinkedHashMap<>(source);
        clone.entrySet().removeIf(entry -> entry.getKey().contains("Snapshot"));
        clone.put("name", "\"" + name + "\"");
        clone.put("VMState", Files.exists(state.resolve("saved-snapshot")) ? "\"saved\"" : "\"poweroff\"");
        Files.createDirectories(Path.of(value(vbox, "--basefolder")).resolve(name));
        save(state, name, clone);
    }

    private static void modifyVm(Path state, List<String> vbox) throws IOException {
        Map<String, String> vm = machine(state, vbox.get(1));
        if (vm.get("VMState").equals("\"saved\"")) {
            fail("VBoxManage: error: The machine is in the saved state");
        }
        if (Files.exists(state.resolve("modifyvm-fails")) && vbox.contains("--vrde")) {
            fail("VBoxManage: error: The machine is locked for a session");
        }
        for (int i = 2; i + 1 < vbox.size(); i += 2) {
            String flag = vbox.get(i).substring(2);
            String value = "\"" + vbox.get(i + 1) + "\"";
            String key = switch (flag) {
                case "clipboard-mode" -> "clipboard";
                case "drag-and-drop" -> "draganddrop";
                case "usb-ohci" -> "usb";
                case "usb-ehci" -> "ehci";
                case "usb-xhci" -> "xhci";
                case "audio-enabled" -> "audio";
                case "accelerate-3d" -> "accelerate3d";
                default -> flag;
            };
            if (key.equals("nic1") && Files.exists(state.resolve("nic-sticks"))) {
                continue;
            }
            vm.put(key, value);
        }
        save(state, vbox.get(1), vm);
    }

    private static void guestControl(Path state, List<String> vbox) throws Exception {
        Map<String, String> vm = machine(state, vbox.get(1));
        if (!vm.get("VMState").equals("\"running\"")) {
            fail("VBoxManage: error: Machine \"" + vbox.get(1) + "\" is not running");
        }
        Path notReady = state.resolve("not-ready");
        if (Files.exists(notReady)) {
            int left = Integer.parseInt(Files.readString(notReady).strip());
            if (left > 0) {
                Files.writeString(notReady, String.valueOf(left - 1));
                fail("VBoxManage: error: The guest execution service is not ready (yet) (VERR_NOT_FOUND)");
            }
        }
        Path expected = state.resolve("password");
        String password = Files.exists(expected) ? Files.readString(expected) : "";
        if (!Files.readString(Path.of(value(vbox, "--passwordfile"))).equals(password)) {
            fail("VBoxManage: error: The specified user was not able to logon on guest "
                    + "(VERR_AUTHENTICATION_FAILURE)");
        }
        boolean windows = vm.getOrDefault("ostype", "").toLowerCase().contains("windows");
        String user = value(vbox, "--username");
        List<String> rest = vbox.subList(vbox.indexOf("--passwordfile") + 2, vbox.size());
        switch (vbox.get(2)) {
            case "mkdir" -> {
                for (String dir : rest.subList(1, rest.size())) {
                    Files.createDirectories(guest(state, dir));
                }
            }
            case "copyto" -> {
                Path target = guest(state, value(rest, "--target-directory"));
                if (!Files.isDirectory(target)) {
                    fail("VBoxManage: error: Destination directory does not exist (VERR_PATH_NOT_FOUND)");
                }
                for (String file : rest.subList(2, rest.size())) {
                    Path host = Path.of(file);
                    Files.copy(host, target.resolve(host.getFileName().toString()), StandardCopyOption.REPLACE_EXISTING);
                }
            }
            case "copyfrom" -> {
                Path target = Path.of(value(rest, "--target-directory"));
                String source = rest.get(rest.size() - 1);
                Path from = guest(state, source);
                if (!Files.exists(from)) {
                    fail("VBoxManage: error: File \"" + source + "\" not found on guest (VERR_FILE_NOT_FOUND)");
                }
                copyTree(from, target.resolve(from.getFileName().toString()));
            }
            case "run" -> run(state, rest, windows, user);
            default -> fail("VBoxManage: error: Unknown guestcontrol command " + vbox.get(2));
        }
    }

    private static void run(Path state, List<String> rest, boolean windows, String user) throws Exception {
        List<String> argv = rest.subList(rest.indexOf("--") + 1, rest.size());
        String line = String.join(" ", argv);
        if (line.contains("echo")) {
            System.out.println(windows ? "C:\\Users\\" + user : "/home/" + user);
        } else if (line.contains("where java") || line.contains("command -v java")) {
            if (Files.exists(state.resolve("no-java"))) {
                System.out.println("INFO: Could not find files for the given pattern(s).");
                System.exit(1);
            }
            System.out.println(windows ? "C:\\Program Files\\Java\\jdk-21\\bin\\java.exe" : "/usr/bin/java");
        } else if (argv.equals(List.of("java", "-version"))) {
            Path version = state.resolve("java-version");
            System.out.println(Files.exists(version) ? Files.readString(version).strip()
                    : "openjdk version \"21.0.5\" 2024-10-15");
        } else if (argv.contains("-jar")) {
            if (!Files.isRegularFile(guest(state, argv.get(argv.indexOf("-jar") + 1)))) {
                System.out.println("Error: Unable to access jarfile");
                System.exit(1);
            }
            String options = value(rest, "--putenv");
            String agent = options.substring("JAVA_TOOL_OPTIONS=-javaagent:".length(), options.indexOf(".jar=") + 4);
            if (!Files.isRegularFile(guest(state, agent))) {
                System.out.println("Error opening zip file or JAR manifest missing : " + agent);
                System.exit(1);
            }
            System.out.println("Picked up JAVA_TOOL_OPTIONS");
            Path events = state.resolve("events");
            if (Files.exists(events)) {
                Path journal = guest(state, option(options, "output"));
                Files.createDirectories(journal.getParent());
                Files.copy(events, journal, StandardCopyOption.REPLACE_EXISTING);
            }
            Path dump = state.resolve("dump.class");
            if (Files.exists(dump)) {
                Path dumps = Files.createDirectories(guest(state, option(options, "dumps")));
                Files.copy(dump, dumps.resolve("Dumped.class"), StandardCopyOption.REPLACE_EXISTING);
            }
            if (Files.exists(state.resolve("run-hangs"))) {
                // VBoxManage stops the guest process at the --timeout of run.
                Thread.sleep(Long.parseLong(value(rest, "--timeout")));
                System.out.println("VBoxManage: error: Process timed out and was terminated");
                System.exit(18);
            }
        } else {
            fail("VBoxManage: error: Unexpected program in the guest: " + line);
        }
    }

    private static String option(String javaToolOptions, String name) {
        String args = javaToolOptions.substring(javaToolOptions.indexOf(".jar=") + 5);
        for (String entry : args.split(",")) {
            if (entry.startsWith(name + "=")) {
                return entry.substring(name.length() + 1);
            }
        }
        throw new IllegalStateException("no " + name + " in " + javaToolOptions);
    }

    /** A path of the guest in the folder guest/ of the test. */
    private static Path guest(Path state, String path) {
        String relative = path.replace(":", "").replace('\\', '/').replaceAll("^/+", "");
        return state.resolve("guest").resolve(relative);
    }

    private static void copyTree(Path from, Path to) throws IOException {
        try (Stream<Path> paths = Files.walk(from)) {
            for (Path path : paths.toList()) {
                Path target = to.resolve(from.relativize(path).toString());
                if (Files.isDirectory(path)) {
                    Files.createDirectories(target);
                } else {
                    Files.createDirectories(target.getParent());
                    Files.copy(path, target, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }

    private interface Change {
        void apply(Map<String, String> vm);
    }

    private static void change(Path state, String name, Change change) throws IOException {
        Map<String, String> vm = machine(state, name);
        change.apply(vm);
        save(state, name, vm);
    }

    /** The lines key="value" of the machine as they are, keys in quotes included. */
    private static Map<String, String> machine(Path state, String name) throws IOException {
        Path file = state.resolve("vm-" + name + ".txt");
        if (!Files.exists(file)) {
            fail("VBoxManage: error: Could not find a registered machine named '" + name + "'");
        }
        Map<String, String> vm = new LinkedHashMap<>();
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            int eq = line.startsWith("\"") ? line.indexOf('"', 1) + 1 : line.indexOf('=');
            vm.put(line.substring(0, eq), line.substring(eq + 1));
        }
        return vm;
    }

    private static void save(Path state, String name, Map<String, String> vm) throws IOException {
        List<String> lines = new ArrayList<>();
        vm.forEach((key, value) -> lines.add(key + "=" + value));
        Files.write(state.resolve("vm-" + name + ".txt"), lines, StandardCharsets.UTF_8);
    }

    private static String value(List<String> args, String flag) {
        int index = args.indexOf(flag);
        if (index < 0 || index + 1 >= args.size()) {
            fail("VBoxManage: error: " + flag + " is missing");
        }
        return args.get(index + 1);
    }

    private static void fail(String message) {
        System.out.println(message);
        System.exit(1);
    }
}
