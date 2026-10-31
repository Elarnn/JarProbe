// Scan launching and reports. Built into a self-contained scanner.jar with an embedded agent.jar.
val jacksonVersion = providers.gradleProperty("jacksonVersion").get()

val agentJar = configurations.dependencyScope("agentJar")
val agentJarFiles = configurations.resolvable("agentJarFiles") {
    extendsFrom(agentJar.get())
}

dependencies {
    implementation(project(":core"))
    implementation(project(":static"))
    implementation("com.fasterxml.jackson.core:jackson-databind:$jacksonVersion")
    // cli does not need the agent classes - only the ready-made agent.jar, to run the jar under inspection with -javaagent.
    add(agentJar.name, project(":agent", "agentJarElements"))
}

tasks.processResources {
    from(agentJarFiles) {
        into("jarprobe")
    }
}

tasks.named<Jar>("jar") {
    archiveBaseName.set("scanner")
    archiveVersion.set("")
    manifest {
        attributes("Main-Class" to "io.github.elarnn.jarprobe.cli.Main")
    }
    from({
        configurations.runtimeClasspath.get().filter { it.exists() }.map { if (it.isDirectory) it else zipTree(it) }
    }) {
        exclude("META-INF/MANIFEST.MF", "META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA", "**/module-info.class")
    }
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
}

// The tests run a full scan over the samples from test-samples, launch the built scanner.jar
// and (for LoaderEnvironment) run agent.jar directly against the fake fixture servers.
tasks.test {
    val samplesDir = rootDir.resolve("test-samples/build/libs")
    val scannerJar = layout.buildDirectory.file("libs/scanner.jar").get().asFile
    dependsOn(":test-samples:samplesJars", tasks.named("jar"))
    inputs.dir(samplesDir)
    inputs.file(scannerJar)
    inputs.files(agentJarFiles)
    systemProperty("jarprobe.samplesDir", samplesDir.absolutePath)
    systemProperty("jarprobe.scannerJar", scannerJar.absolutePath)
    // agentJarFiles is resolved only here, in doFirst: by this point :agent:jar has already run
    // (via processResources), and Test does not unwrap systemProperty(..., Provider) lazily.
    doFirst {
        systemProperty("jarprobe.agentJar", agentJarFiles.get().singleFile.absolutePath)
    }
}
