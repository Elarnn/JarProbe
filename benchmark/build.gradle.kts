val jacksonVersion = providers.gradleProperty("jacksonVersion").get()
dependencies {
    testImplementation(project(":core"))
    testImplementation(project(":cli"))
    testImplementation("com.fasterxml.jackson.core:jackson-databind:$jacksonVersion")
}

val replayFolder = providers.gradleProperty("jarprobeReports")
val baseline = providers.gradleProperty("jarprobeBaseline")
val output = layout.buildDirectory.file("reports/benchmark.json")
tasks.test {
    systemProperty("benchmark.output", output.get().asFile.absolutePath)
    systemProperty("benchmark.reports", replayFolder.orNull ?: "")
    systemProperty("benchmark.baseline", baseline.orNull ?: "")
    outputs.upToDateWhen { false }
    testLogging.showStandardStreams = true
}
