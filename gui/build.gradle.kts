// JavaFX GUI: a window on top of the same scanning code as the CLI. Built into jarprobe-gui.jar.
plugins {
    application
}

val javafxVersion = providers.gradleProperty("javafxVersion").get()

// JavaFX native libraries differ per platform - we take the build for the OS the build runs on.
val javafxPlatform = run {
    val os = System.getProperty("os.name").lowercase()
    val arm = System.getProperty("os.arch") in setOf("aarch64", "arm64")
    when {
        os.contains("win") -> "win"
        os.contains("mac") -> if (arm) "mac-aarch64" else "mac"
        else -> if (arm) "linux-aarch64" else "linux"
    }
}

dependencies {
    implementation(project(":core"))
    implementation(project(":cli"))
    for (module in listOf("base", "graphics", "controls")) {
        implementation("org.openjfx:javafx-$module:$javafxVersion:$javafxPlatform")
    }
}

application {
    // The launching class does not extend Application: otherwise java looks for JavaFX on the module path and does not start from the classpath.
    mainClass.set("io.github.elarnn.jarprobe.gui.GuiLauncher")
}

tasks.named<Jar>("jar") {
    archiveBaseName.set("jarprobe-gui")
    archiveVersion.set("")
    manifest {
        attributes("Main-Class" to application.mainClass.get())
    }
    from({
        configurations.runtimeClasspath.get().filter { it.exists() }.map { if (it.isDirectory) it else zipTree(it) }
    }) {
        exclude("META-INF/MANIFEST.MF", "META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA", "**/module-info.class")
    }
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
}

// JarProbe.exe with the logo and its own Java: a folder that works without an installed Java. Windows only.
// jpackage leaves java.exe out of the runtime by default, but the scanned programs are started with it; they may also
// need any module of the JDK, so the runtime has all of them.
val exe by tasks.registering(Exec::class) {
    description = "Builds build/exe/JarProbe with JarProbe.exe"
    group = "distribution"
    onlyIf("jpackage builds an exe only on Windows") { javafxPlatform == "win" }
    val jar = tasks.named<Jar>("jar").flatMap { it.archiveFile }
    val icon = file("icon/jarprobe.ico")
    val input = layout.buildDirectory.dir("exe-input").get().asFile
    val output = layout.buildDirectory.dir("exe").get().asFile
    val jdk = javaToolchains.launcherFor(java.toolchain).get().metadata.installationPath.asFile
    inputs.files(jar, icon)
    outputs.dir(output)
    doFirst {
        delete(input, output)
        copy {
            from(jar)
            into(input)
        }
    }
    commandLine(
        jdk.resolve("bin/jpackage.exe"), "--type", "app-image",
        "--name", "JarProbe", "--app-version", version, "--icon", icon,
        "--vendor", "Elarnn", "--description", "JarProbe", "--copyright", "Elarnn, MPL-2.0",
        "--input", input, "--main-jar", "jarprobe-gui.jar", "--dest", output,
        "--module-path", jdk.resolve("jmods"), "--add-modules", "ALL-MODULE-PATH",
        "--jlink-options", "--strip-debug --no-header-files --no-man-pages --compress=zip-6",
    )
}

tasks.register<Zip>("exeZip") {
    description = "Packs JarProbe.exe for a release"
    group = "distribution"
    onlyIf("there is no exe on other systems") { javafxPlatform == "win" }
    from(exe)
    from(rootDir) {
        include("LICENSE", "THIRD-PARTY-NOTICES", "licenses/**")
        into("JarProbe")
    }
    archiveFileName.set("jarprobe-windows-x64.zip")
    destinationDirectory.set(layout.buildDirectory.dir("distributions"))
}

// The window tests build a real report from the test-samples and render the screens to PNG (build/screenshots).
// JavaFX does not start without a display - such tests are skipped rather than failing.
tasks.test {
    val samplesDir = rootDir.resolve("test-samples/build/libs")
    dependsOn(":test-samples:samplesJars")
    inputs.dir(samplesDir)
    systemProperty("jarprobe.samplesDir", samplesDir.absolutePath)
    systemProperty("jarprobe.screenshotsDir", layout.buildDirectory.dir("screenshots").get().asFile.absolutePath)
    // The language switch saves its choice: into the build folder, never into the real ~/.jarprobe.
    val settings = layout.buildDirectory.file("test-settings/settings.properties").get().asFile
    systemProperty("jarprobe.settings", settings.absolutePath)
    doFirst { settings.delete() }
}
