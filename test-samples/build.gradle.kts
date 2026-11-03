// Synthetic test jar samples. They only imitate suspicious behavior:
// network - localhost only, files - only fake ones in a temp folder, commands - harmless.
// Each sample lives in its own package under samples.<name> and is built into a separate jar
// by a task registered via registerSampleJar.

val sampleJarTasks = mutableListOf<TaskProvider<Jar>>()

fun registerSampleJar(sampleName: String, mainClass: String, packagePath: String, configure: Jar.() -> Unit = {}) {
    val taskName = sampleName.split("-").joinToString("") { it.replaceFirstChar(Char::uppercase) }
        .replaceFirstChar(Char::lowercase) + "Jar"

    val jarTask = tasks.register<Jar>(taskName) {
        group = "samples"
        description = "Собирает тестовый образец $sampleName в отдельный jar"
        archiveBaseName.set(sampleName)
        archiveVersion.set("")
        from(sourceSets.main.get().output) {
            include("$packagePath/**")
        }
        manifest {
            attributes("Main-Class" to mainClass)
        }
        configure()
    }
    sampleJarTasks.add(jarTask)
}

registerSampleJar(
    sampleName = "net-sample",
    mainClass = "io.github.elarnn.jarprobe.samples.net.NetSample",
    packagePath = "io/github/elarnn/jarprobe/samples/net",
)

registerSampleJar(
    sampleName = "file-sample",
    mainClass = "io.github.elarnn.jarprobe.samples.file.FileSample",
    packagePath = "io/github/elarnn/jarprobe/samples/file",
)

registerSampleJar(
    sampleName = "exec-sample",
    mainClass = "io.github.elarnn.jarprobe.samples.exec.ExecSample",
    packagePath = "io/github/elarnn/jarprobe/samples/exec",
)

registerSampleJar(
    sampleName = "loader-sample",
    mainClass = "io.github.elarnn.jarprobe.samples.loader.LoaderSample",
    packagePath = "io/github/elarnn/jarprobe/samples/loader",
)

// A library that lies inside mod-sample as a nested jar (like Fabric's jar-in-jar).
val modLibJar = tasks.register<Jar>("modLibJar") {
    archiveBaseName.set("mod-lib")
    archiveVersion.set("")
    destinationDirectory.set(layout.buildDirectory.dir("mod-lib"))
    from(sourceSets.main.get().output) {
        include("io/github/elarnn/jarprobe/samples/modlib/**")
    }
}

registerSampleJar(
    sampleName = "mod-sample",
    mainClass = "io.github.elarnn.jarprobe.samples.mod.ModSample",
    packagePath = "io/github/elarnn/jarprobe/samples/mod",
) {
    from("src/mod-sample/resources")
    from(modLibJar) {
        into("META-INF/jars")
    }
}

registerSampleJar(
    sampleName = "fabric-mod-sample",
    mainClass = "io.github.elarnn.jarprobe.samples.fabricmod.FabricModInit",
    packagePath = "io/github/elarnn/jarprobe/samples/fabricmod",
) {
    from("src/fabric-mod-sample/resources")
}

registerSampleJar(
    sampleName = "forge-mod-sample",
    mainClass = "io.github.elarnn.jarprobe.samples.forgemod.ForgeModInit",
    packagePath = "io/github/elarnn/jarprobe/samples/forgemod",
) {
    from("src/forge-mod-sample/resources")
    // Forge annotation stubs (see net/minecraftforge/fml/common/Mod.java) - for this sample only.
    from(sourceSets.main.get().output) {
        include("net/minecraftforge/**")
    }
}

registerSampleJar(
    sampleName = "relaunch-sample",
    mainClass = "io.github.elarnn.jarprobe.samples.relaunch.RelaunchSample",
    packagePath = "io/github/elarnn/jarprobe/samples/relaunch",
)

registerSampleJar(
    sampleName = "date-bomb-sample",
    mainClass = "io.github.elarnn.jarprobe.samples.datebomb.DateBombSample",
    packagePath = "io/github/elarnn/jarprobe/samples/datebomb",
)

registerSampleJar(
    sampleName = "event-mod-sample",
    mainClass = "io.github.elarnn.jarprobe.samples.eventmod.EventModSample",
    packagePath = "io/github/elarnn/jarprobe/samples/eventmod",
)

registerSampleJar(
    sampleName = "vm-check-sample",
    mainClass = "io.github.elarnn.jarprobe.samples.vmcheck.VmCheckSample",
    packagePath = "io/github/elarnn/jarprobe/samples/vmcheck",
)

tasks.register("samplesJars") {
    group = "samples"
    description = "Собирает все тестовые образцы в отдельные jar-файлы"
    dependsOn(sampleJarTasks)
}

tasks.named("assemble") {
    dependsOn("samplesJars")
}

tasks.named<Jar>("jar") {
    enabled = false
}
