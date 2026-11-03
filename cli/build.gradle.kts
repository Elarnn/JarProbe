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

// "jarprobe scan ..." instead of "java -jar scanner.jar scan ...": the jar and two thin launchers in
// build/jarprobe. Put that folder on PATH. The launchers are generated here so that the line endings
// stay right whatever git does to the checkout (CRLF for .cmd, LF for the shell script).
val launcher = tasks.register("launcher") {
    val jarTask = tasks.named<Jar>("jar")
    val target = rootProject.layout.buildDirectory.dir("jarprobe")
    dependsOn(jarTask)
    inputs.file(jarTask.flatMap { it.archiveFile })
    outputs.dir(target)
    doLast {
        val dir = target.get().asFile
        dir.mkdirs()
        jarTask.get().archiveFile.get().asFile.copyTo(dir.resolve("scanner.jar"), overwrite = true)
        val cmd = listOf(
            "@echo off",
            "if defined JARPROBE_JAVA goto run",
            "if defined JAVA_HOME (set \"JARPROBE_JAVA=%JAVA_HOME%\\bin\\java.exe\") else (set \"JARPROBE_JAVA=java\")",
            ":run",
            "\"%JARPROBE_JAVA%\" -jar \"%~dp0scanner.jar\" %*",
            "exit /b %ERRORLEVEL%"
        ).joinToString("\r\n", postfix = "\r\n")
        dir.resolve("jarprobe.cmd").writeText(cmd)
        val sh = listOf(
            "#!/bin/sh",
            "here=\$(cd \"\$(dirname \"\$0\")\" && pwd)",
            "if [ -n \"\$JARPROBE_JAVA\" ]; then java=\"\$JARPROBE_JAVA\"",
            "elif [ -n \"\$JAVA_HOME\" ]; then java=\"\$JAVA_HOME/bin/java\"; else java=java; fi",
            "exec \"\$java\" -jar \"\$here/scanner.jar\" \"\$@\""
        ).joinToString("\n", postfix = "\n")
        dir.resolve("jarprobe").apply {
            writeText(sh)
            setExecutable(true)
        }
    }
}

tasks.named("assemble") {
    dependsOn(launcher)
}
