# JarProbe

![JarProbe - malware scanner for Minecraft mods and plugins](docs/social-preview.png)

A scanner for malicious code in Minecraft mods and plugins, and in Java applications in general.

- **Static analysis** reads the bytecode without running it.
- **Dynamic analysis** runs the jar under a Java agent that records network, file, process and class loading activity.
- **The report** links both by class and method and gives a risk score from 0 to 100.

Supported: **Fabric, Forge and NeoForge mods, Bukkit/Spigot/Paper plugins and ordinary Java applications.**
Plugins usually get static analysis only: most have no entry point to run on their own.

| Home screen | Report |
|---|---|
| ![Home screen](docs/home.png) | ![Report](docs/report.png) |

## Detection results

**In our test, JarProbe flagged all 8 malicious files, and rated none of the 17 clean mods as dangerous.**

| Test files | Marked SUSPICIOUS or higher | Rated dangerous (60+) |
|---|---|---|
| **Real malware**: 8 stealers, loaders and infected mods | **8 of 8** | **5 of 8** |
| **Clean mods**: 17, including Sodium, Iris and Fabric API | 2 of 17 | **0 of 17** |

The counts are the same without the hash database. The three malicious files that did not reach 60 scored 45, and so did
the two false alarms, spark and Xaero's Minimap. A SUSPICIOUS result therefore means "check by hand", not "malware".

<sub>Static analysis only, December 2026 – January 2027. Three of the malicious files are listed in MalwareBazaar, the
others are from our own collection and were labelled by us. The sample is small and the rules were tuned on part of it,
so results on new malware may be weaker.</sub>

## Download

Get a build from the [Releases](https://github.com/Elarnn/JarProbe/releases) page.

- `jarprobe-windows-x64.zip` - the window for Windows, Java included. Unpack it and run `JarProbe.exe`.
- `jarprobe-gui-windows-x64.jar` - the same window as one small jar. Needs Java 21.
- `jarprobe-<version>.zip` - the command line for any OS. Needs Java 21.

The exe is not signed, so Windows may show a SmartScreen warning on the first start.

On Linux and macOS build the window from source (see [Build](#build)).

> **Warning:** Local mode runs the jar with your permissions. The agent only watches and blocks nothing.
> For unknown files use static analysis, the sandbox or a disposable virtual machine.

## Usage

**Window:** drop a jar and start the check. The report can be exported to HTML and JSON.

Drop a folder or several jars to check them one after another. **Auto** picks the run for each jar: client-only Fabric
mods start in a client, other mods on a server of their loader, programs with `java -jar`. **Client** and **Server** use
one way for all. Before the start the window shows how many jars run and how. Mods in the folder do not see each other,
and one failed jar does not stop the rest. Turn on **Static analysis only** to check the folder without running it.

**Command line:**

```
jarprobe scan mod.jar --static-only            # do not run the jar
jarprobe scan app.jar --sandbox                # run it in the sandbox
jarprobe scan mod.jar --server                 # run a mod through a prepared loader server
jarprobe scan mod.jar --html report.html       # save the report, --json works too
jarprobe batch mods --json batch.json          # static scan of a whole folder
```

Without `--sandbox` or `--static-only` the command line runs the jar **locally**. Run `jarprobe` without arguments
to see all options. The interface is in English; add `--lang ru` or use the EN/RU buttons for Russian.

## Sandbox

The window uses the sandbox by default. The jar runs under Bubblewrap with no internet, no access to your desktop
or files, and limits on memory, processes and time.

- **Windows:** needs WSL 2 with a distribution named `Ubuntu` (x86-64, tested on 24.04), a non-root default user and
  systemd.
- **Linux:** works on an Ubuntu host.
- `jarprobe sandbox-setup` checks that everything is ready. The first run downloads Bubblewrap and a Java runtime.

Isolation is not proof that a file is safe.

## What it catches

- **Known malware.** The SHA-256 of the jar is compared with a bundled database of malicious Minecraft files, collected
  from public research and MalwareBazaar. A file that matches is never run.
- **Corrupted classes.** Malware breaks its class files on purpose, so that decompilers and scanners fail on them and
  show nothing. JarProbe reports such a class as a finding of its own and still reads the strings in it to find links
  and paths to passwords and sessions.
- **Virtual machine checks.** Some malware stays quiet in a virtual machine. JarProbe reports such checks, and when the
  code reads a system property that names one (VirtualBox, VMware, QEMU, WSL and others), the agent returns an ordinary
  value. Other signs of a virtual machine are not hidden.
- **Hidden content.** Base64 and hex strings are decoded, also when one is wrapped in the other, to find links,
  webhooks and Java classes inside. Code that takes its next address from a paste service or a blockchain contract is
  recognised too.
- **Second stages.** Nested jars are scanned as well. Classes that the code creates while it runs are saved and
  analysed, and the agent follows the program into every Java process it starts.
- **Obfuscation.** Method names assembled at runtime, hidden reflection calls and unusual amounts of `invokedynamic`.

## Running mods in a client

Client-only mods do not start on a server, so JarProbe can download a Minecraft client and run the mod in it. This
works in the window only, for Fabric mods, in the sandbox or locally.

1. Choose **Sandbox** or **Local**, then **Client**, and drop one or several jars. **Auto** picks the client by itself
   for client-only mods: in the sandbox always, in the local mode for a folder or several jars.
2. Accept the Minecraft EULA. You need to own Minecraft Java Edition.
3. JarProbe picks the Minecraft and Fabric versions that fit the mod and downloads them from the official servers,
   with Fabric API. The next mod that fits the same client starts without downloading it again.

Each jar starts separately and without your account. The run ends when the client has loaded or the time is up.

- **Sandbox:** no game window and no internet.
- **Local:** a small game window opens and closes by itself. Nothing is isolated, so use a disposable virtual machine.
  Needs 64-bit Windows or Linux with OpenGL 3.2: in VirtualBox turn on **Display → 3D Acceleration** and install Guest
  Additions.

Minecraft 1.19 and newer that runs on Java 21 is supported; clients are stored in
`~/.jarprobe/clients`. If a mod needs other mods, put them into `jarprobe-deps/` inside the client folder.

## Running mods through a server

A mod has no `Main-Class`, so its loader has to start it. Put prepared servers with an accepted `eula.txt` into
`~/.jarprobe/servers`, one folder each; JarProbe picks the one that fits the mod and works on a copy.

- Put dependencies of the mod, such as Fabric API, into `jarprobe-deps/` inside the server folder.
- If no server fits, `--install-server --accept-minecraft-eula` downloads one, and Java if it is missing.
  Without both flags no server is downloaded.
- Minecraft older than 1.17 is not supported.
- **Clear cache** in the window deletes downloaded servers, clients and Java. Servers you prepared stay.

## Reading the result

| Score | Band |
|---|---|
| 0–14 | SAFE |
| 15–34 | LOW_RISK |
| 35–59 | SUSPICIOUS |
| 60–84 | HIGH_RISK |
| 85–100 | MALICIOUS |

The score is a heuristic. SAFE only means that this scan found nothing, so also check the coverage in the report:
code that did not run was not observed.

An exact SHA-256 match with a known malicious file scores 100, and the jar is not run. The hash database comes with
each release, and static analysis sends nothing over the network. Add your own hashes to
`~/.jarprobe/signatures.tsv`, one per line: SHA-256, name and source separated by tabs.

## Build

```
./gradlew build        # command line in build/jarprobe/
./gradlew :gui:run     # the window
./gradlew :gui:exeZip  # JarProbe.exe with Java inside, Windows only
```

| Module | Contents |
|---|---|
| `core` | shared model of findings |
| `static` | bytecode analysis on ASM |
| `agent` | Java agent for dynamic analysis |
| `cli` | scans, sandbox, reports |
| `gui` | JavaFX window |
| `test-samples` | harmless samples that imitate suspicious behaviour |
| `benchmark` | regression check of verdicts, `./gradlew :benchmark:test` |

Before a release, update `cli/src/main/resources/jarprobe/signatures.tsv` and the date in its `# Updated` line.

## License

[Mozilla Public License 2.0](LICENSE). Bundled libraries and the font are listed in
[THIRD-PARTY-NOTICES](THIRD-PARTY-NOTICES) and the [licenses](licenses) folder.
