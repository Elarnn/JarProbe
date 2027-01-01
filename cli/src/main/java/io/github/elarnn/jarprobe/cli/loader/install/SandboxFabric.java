package io.github.elarnn.jarprobe.cli.loader.install;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.elarnn.jarprobe.cli.loader.*;
import java.io.IOException;
import java.net.URI;
import java.nio.file.*;
import java.util.*;
import java.util.function.Consumer;
import java.util.jar.*;
import static io.github.elarnn.jarprobe.core.Lang.t;

/** Assemble an offline template from data only. No installer or mod runs on the host. */
public final class SandboxFabric {
    private static final Version BASE = Version.of("1.21.1");
    private static final Version TESTED = Version.of("0.16.14");
    private static final String API = "net/fabricmc/fabric-api/fabric-api/";
    private final Sources sources;
    private final Downloads downloads;
    private final URI maven;
    private final ObjectMapper json = new ObjectMapper();

    public SandboxFabric() {
        this(Sources.OFFICIAL, URI.create(Sources.OFFICIAL.fabricMaven()));
    }

    SandboxFabric(Sources sources, URI maven) {
        this.sources = sources;
        this.maven = maven;
        downloads = new Downloads(sources);
    }

    public Optional<InstallPlan> plan(Path jar, Path library) throws IOException, InterruptedException {
        var read = ModRequirements.read(jar);
        if (read.isEmpty()) return Optional.empty();
        var mod = read.get();
        if (mod.loader() != LoaderType.FABRIC || ServerMod.clientOnly(jar)
                || !mod.java().allows(Version.of("21"))) return Optional.empty();
        if (TemplateLibrary.choose(library, TemplateLibrary.list(library), mod).isPresent()) return Optional.empty();
        return select(mod, library);
    }

    Optional<InstallPlan> select(ModRequirements mod, Path library) throws IOException, InterruptedException {
        var options = new ServerCatalog(sources, downloads).options(LoaderType.FABRIC);
        var hint = Version.parse(mod.fileMinecraft()).orElse(BASE);
        var selected = options.stream().filter(o -> mod.minecraft().allows(o.minecraft()))
                .filter(o -> JavaRuntimes.need(o.minecraft()).accepts(21))
                .min(Comparator.comparingInt(o -> o.minecraft().equals(hint) ? 0 : o.minecraft().equals(BASE) ? 1 : 2));
        if (selected.isEmpty()) return Optional.empty();
        Version mc = selected.get().minecraft();
        // Prefer the tested release for 1.21.1 even after Fabric moves its stable flag.
        var loader = mc.equals(BASE) && mod.loaderVersion().allows(TESTED) ? Optional.of(TESTED)
                : selected.get().loaderVersions().stream().filter(mod.loaderVersion()::allows).findFirst();
        return loader.map(v -> new InstallPlan(LoaderType.FABRIC, mc, v,
                URI.create(sources.fabricLoaders() + "/" + mc + "/" + v + "/server/json"),
                -1, library, null, 21, sources.minecraftEula()));
    }

    public void install(InstallPlan plan, boolean accepted, Consumer<String> progress)
            throws IOException, InterruptedException {
        if (!accepted || plan.loader() != LoaderType.FABRIC) throw new IllegalStateException("Fabric EULA required");
        Path target = plan.target();
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS))
            throw new IOException(t("Server folder already exists: ", "Папка сервера уже существует: ") + target);
        Files.createDirectories(plan.library());
        Path temp = Files.createTempDirectory(plan.library(), ".jarprobe-install-");
        try {
            minecraft(plan.minecraft().toString(), temp.resolve("server.jar"), progress);
            var classpath = new ArrayList<String>();
            for (var lib : json.readTree(downloads.text(plan.installer())).path("libraries")) {
                String relative = libraryPath(lib.path("name").asText());
                Path file = temp.resolve("libraries").resolve(relative);
                Files.createDirectories(file.getParent());
                artifact(relative, file, progress);
                classpath.add("libraries/" + relative);
            }
            if (classpath.isEmpty()) throw new IOException("Empty Fabric server profile");
            Files.write(temp.resolve("jarprobe-classpath.txt"), classpath);
            Manifest manifest = new Manifest();
            var attrs = manifest.getMainAttributes();
            attrs.putValue("Manifest-Version", "1.0");
            attrs.putValue("Main-Class", "net.fabricmc.loader.impl.launch.server.FabricServerLauncher");
            attrs.putValue("Class-Path", String.join(" ", classpath));
            try (var jar = new JarOutputStream(Files.newOutputStream(temp.resolve("fabric-server-launch.jar")), manifest)) {
                jar.finish();
            }
            fabricApi(plan, temp, progress);
            var info = ServerTemplate.describe(temp).orElseThrow(() -> new IOException("Missing Fabric server"));
            if (!plan.minecraft().equals(info.minecraft()) || !plan.loaderVersion().equals(info.loaderVersion()))
                throw new IOException("Fabric profile version mismatch");
            ServerInstaller.acceptEula(temp, plan);
            progress.accept(t("Saving server to ", "Сохраняю сервер в ") + target);
            Files.move(temp, target);
        } finally {
            if (Files.exists(temp)) ServerInstaller.deleteTree(temp);
        }
    }

    static String libraryPath(String coordinate) throws IOException {
        var parts = coordinate.split(":", -1);
        for (String part : parts)
            if (!part.matches("[a-zA-Z0-9_][a-zA-Z0-9_+.-]*") || part.contains(".."))
                throw new IOException("Invalid Fabric library name");
        if (parts.length != 3) throw new IOException("Invalid Fabric coordinate");
        return parts[0].replace('.', '/') + "/" + parts[1] + "/" + parts[2] + "/" + parts[1] + "-" + parts[2] + ".jar";
    }

    void artifact(String relative, Path file, Consumer<String> progress) throws IOException, InterruptedException {
        URI url = maven.resolve(relative);
        progress.accept(t("Downloading ", "Скачиваю ") + file.getFileName());
        String expected = downloads.publishedSha1(url).orElseThrow(() -> new IOException("Missing SHA-1: " + url));
        downloads.verifyHash(url, downloads.download(url, file, ignored -> {}), expected);
    }

    // Only the official Fabric API goes in the dependency pool. ServerDependencies selects it when needed.
    void fabricApi(InstallPlan plan, Path temp, Consumer<String> progress) throws IOException, InterruptedException {
        var versions = ServerCatalog.xmlValues(downloads.text(maven.resolve(API + "maven-metadata.xml")), "version");
        var api = versions.stream().filter(v -> v.endsWith("+" + plan.minecraft()))
                .filter(v -> v.matches("[0-9.]+[+][0-9.]+")).reduce((a,b) -> b);
        if (api.isEmpty()) return;
        Path pool = Files.createDirectory(temp.resolve(ServerDependencies.POOL));
        artifact(libraryPath("net.fabricmc.fabric-api:fabric-api:" + api.get()), pool.resolve("fabric-api.jar"), progress);
    }

    private void minecraft(String version, Path file, Consumer<String> progress) throws IOException, InterruptedException {
        for (JsonNode entry : json.readTree(downloads.text(sources.minecraftVersions())).path("versions")) {
            if (!version.equals(entry.path("id").asText()) || !"release".equals(entry.path("type").asText())) continue;
            var server = json.readTree(downloads.text(URI.create(entry.path("url").asText()))).path("downloads").path("server");
            URI url = URI.create(server.path("url").asText());
            long size = Math.max(1, server.path("size").asLong());
            String actual = downloads.download(url, file, n -> progress.accept("Minecraft " + version + " · " + (100*n/size) + "%"));
            downloads.verifyHash(url, actual, server.path("sha1").asText());
            return;
        }
        throw new IOException("Missing Minecraft release " + version);
    }
}
