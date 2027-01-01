package io.github.elarnn.jarprobe.cli.loader.install;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.elarnn.jarprobe.cli.loader.*;
import java.io.IOException;
import java.net.URI;
import java.nio.file.*;
import java.util.*;
import java.util.function.Consumer;
import static io.github.elarnn.jarprobe.core.Lang.t;

/**
 * Data-only client provisioning. No paths or download addresses from the sample.
 * The sandbox always gets a Linux client; a local run gets one with the natives of this system.
 */
public final class ClientInstaller {
    static final String WINDOWS_DIR = "windows";
    private static final boolean WINDOWS = System.getProperty("os.name").startsWith("Windows");
    private static final JavaRuntimes.Need JAVA = new JavaRuntimes.Need(21, 21, 21, "Java 21");

    private final boolean local;
    private final Sources sources = Sources.OFFICIAL;
    private final Downloads downloads = new Downloads(sources);
    private final ObjectMapper json = new ObjectMapper();
    private final SandboxFabric fabric = new SandboxFabric();

    /** @param local for a run on this machine, not in the sandbox */
    public ClientInstaller(boolean local) {
        this.local = local;
    }

    public static Path cache() { return Path.of(System.getProperty("user.home"), ".jarprobe", "clients"); }

    /** Clients with Windows natives lie apart, so that the sandbox never picks one of them. */
    public static Path cache(boolean local) {
        return local && WINDOWS ? cache().resolve(WINDOWS_DIR) : cache();
    }

    /** Whether a client can run on this machine without the sandbox. */
    public static boolean localSupported() {
        return List.of("windows", "linux").contains(String.valueOf(JavaInstaller.system()))
                && "x64".equals(JavaInstaller.architecture());
    }

    /** The Java of a local client: the same version as in the sandbox. */
    public static Optional<Path> java() {
        return JavaRuntimes.discover().pick(JAVA, null).map(JavaRuntimes.Install::executable);
    }

    public Path prepare(Path jar, Path cache, boolean accepted, Consumer<String> status)
            throws IOException, InterruptedException {
        if (!accepted) throw new IOException("Minecraft EULA required");
        var mod = ServerMod.read(jar,true).orElseThrow(() -> new IOException(
                t("No compatible client metadata", "Нет метаданных для клиентского запуска"))).requirements();
        if (mod.loader() != LoaderType.FABRIC || !mod.java().allows(Version.of("21")))
            throw new IOException(t("Requires Fabric and Java 21 compatibility", "Нужен Fabric с поддержкой Java 21"));
        if (local && !localSupported())
            throw new IOException(t("A local client needs 64-bit Windows or Linux", "Для локального клиента нужна 64-битная Windows или Linux"));
        if (local && java().isEmpty()) {
            var javas = new JavaInstaller(sources);
            javas.install(javas.plan(21, JavaRuntimes.managedDir()).orElseThrow(() -> new IOException(
                    t("Java 21 was not found", "Java 21 не найдена"))), status);
        }
        Files.createDirectories(cache);
        var existing = cached(cache,mod);
        if (existing.isPresent()) return existing.get();
        status.accept(t("Selecting Minecraft and Fabric", "Подбор Minecraft и Fabric"));
        var plan = fabric.select(mod, cache).orElseThrow(() -> new IOException("No compatible Minecraft client"));
        if (plan.minecraft().compareTo(Version.of("1.19")) < 0)
            throw new IOException(t("The client needs Minecraft 1.19 or newer", "Для клиента нужен Minecraft 1.19 или новее"));
        Path tmp = Files.createTempDirectory(cache, ".client-");
        try {
            install(plan, tmp, status);
            Files.move(tmp, plan.target());
            return plan.target();
        } finally {
            if (Files.exists(tmp)) ServerInstaller.deleteTree(tmp);
        }
    }

    static Optional<Path> cached(Path cache, ModRequirements mod) throws IOException {
        Version hint = Version.parse(mod.fileMinecraft()).filter(mod.minecraft()::allows).orElse(null);
        Path best = null;
        Version newest = null;
        try (var dirs = Files.list(cache)) {
            for (var dir : dirs.sorted().toList()) {
                if (!dir.getFileName().toString().startsWith("fabric-")
                        || !Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)
                        || !Files.isRegularFile(dir.resolve("client.info"), LinkOption.NOFOLLOW_LINKS)
                        || !Files.isRegularFile(dir.resolve("client.jar"), LinkOption.NOFOLLOW_LINKS)
                        || !Files.isRegularFile(dir.resolve("classpath.txt"), LinkOption.NOFOLLOW_LINKS)) continue;
                var meta = Files.readAllLines(dir.resolve("client.info"));
                if (meta.size() != 3) continue;
                Version mc = Version.parse(meta.get(0)).orElse(null);
                Version loader = Version.parse(meta.get(1)).orElse(null);
                if (mc == null || loader == null || !mod.minecraft().allows(mc)
                        || !mod.loaderVersion().allows(loader) || !JavaRuntimes.need(mc).accepts(21)) continue;
                if (mc.equals(hint)) return Optional.of(dir);
                if (newest == null || newest.compareTo(mc)<0) {
                    best = dir;
                    newest = mc;
                }
            }
        }
        return Optional.ofNullable(best);
    }

    private void install(InstallPlan plan, Path tmp, Consumer<String> status) throws IOException, InterruptedException {
        String mc = plan.minecraft().toString();
        JsonNode version = null;
        for (var v : json.readTree(downloads.text(sources.minecraftVersions())).path("versions")) {
            if (mc.equals(v.path("id").asText()) && "release".equals(v.path("type").asText())) {
                version = json.readTree(downloads.text(URI.create(v.path("url").asText())));
                break;
            }
        }
        if (version == null || version.path("javaVersion").path("majorVersion").asInt() > 21)
            throw new IOException("Unsupported Minecraft runtime " + mc);
        status.accept("Minecraft " + mc);
        fetch(version.path("downloads").path("client"), tmp.resolve("client.jar"));
        Path libs = Files.createDirectory(tmp.resolve("libraries"));
        var cp = new ArrayList<String>();
        String profile = sources.fabricLoaders() + "/" + mc + "/" + plan.loaderVersion() + "/profile/json";
        for (var lib : json.readTree(downloads.text(URI.create(profile))).path("libraries")) {
            String name = SandboxFabric.libraryPath(lib.path("name").asText());
            String file = Path.of(name).getFileName().toString();
            fabric.artifact(name, libs.resolve(file), status);
            cp.add("libraries/" + file);
        }
        int count = 0;
        for (var lib : version.path("libraries")) {
            if (!fits(lib, local && WINDOWS)) continue;
            JsonNode artifact = lib.path("downloads").path("artifact");
            String file = artifact.path("path").asText().replaceFirst("^.*/", "");
            if (!file.matches("[A-Za-z0-9_+.-]+[.]jar")) throw new IOException("Invalid library name");
            status.accept(t("Library ", "Библиотека ") + (++count) + " · " + file);
            fetch(artifact, libs.resolve(file));
            cp.add("libraries/" + file);
        }
        cp.add("client.jar");
        Files.write(tmp.resolve("classpath.txt"), cp);
        status.accept(t("Fonts and language files", "Шрифты и переводы"));
        var index = version.path("assetIndex");
        String id = index.path("id").asText();
        if (!id.matches("[0-9.]+")) throw new IOException("Invalid asset index");
        Path indexes = Files.createDirectories(tmp.resolve("assets/indexes"));
        Path raw = tmp.resolve("index.tmp");
        fetch(index, raw);
        var reduced = json.createObjectNode();
        var objects = reduced.putObject("objects");
        for (var entry : json.readTree(raw.toFile()).path("objects").properties()) {
            if (!needed(entry.getKey())) continue;
            String hash = entry.getValue().path("hash").asText();
            if (!hash.matches("[a-f0-9]{40}")) throw new IOException("Invalid asset hash");
            String rel = hash.substring(0,2) + "/" + hash;
            Path file = tmp.resolve("assets/objects").resolve(rel);
            Files.createDirectories(file.getParent());
            URI url = URI.create("https://resources.download.minecraft.net/" + rel);
            if (!Files.exists(file)) downloads.verifyHash(url,downloads.download(url,file,n -> {}),hash);
            objects.set(entry.getKey(),entry.getValue());
        }
        Files.delete(raw);
        json.writeValue(indexes.resolve(id + ".json").toFile(), reduced);
        fabric.fabricApi(plan, tmp, status);
        Files.write(tmp.resolve("client.info"), List.of(mc, plan.loaderVersion().toString(), id));
    }

    static boolean needed(String name) {
        if (name.endsWith(".ogg")) return false;
        return name.startsWith("minecraft/font/") || name.equals("minecraft/lang/ru_ru.json")
                || name.equals("minecraft/lang/en_us.json") || name.startsWith("minecraft/icons/");
    }

    static boolean fits(JsonNode lib, boolean windows) {
        String system = windows ? "windows" : "linux";
        boolean allowed = !lib.has("rules");
        for (var rule : lib.path("rules")) {
            var os = rule.path("os");
            if (rule.has("features") || !system.equals(os.path("name").asText(system))
                    || !"amd64".equals(os.path("arch").asText("amd64"))) continue;
            allowed = "allow".equals(rule.path("action").asText());
        }
        // The rules name only the system: the processor is in the name of the library.
        return allowed && !lib.path("name").asText().matches(".*(linux-aarch_?64|windows-(x86|arm64))$");
    }

    private void fetch(JsonNode data, Path file) throws IOException, InterruptedException {
        URI url = URI.create(data.path("url").asText());
        downloads.verifyHash(url, downloads.download(url, file, n -> {}),data.path("sha1").asText());
    }
}
