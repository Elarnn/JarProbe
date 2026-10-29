// Synthetic test jar samples (behavior imitation only).
// Each sample lives in its own package under samples.<name> and is built into a separate jar
// by a task registered via registerSampleJar.

val sampleJarTasks = mutableListOf<TaskProvider<Jar>>()

fun registerSampleJar(sampleName: String, mainClass: String, packagePath: String) {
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
