import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

// Java agent for dynamic analysis (premain/agentmain).
//
// The module contains two source sets:
// - main: the agent itself and the ASM transformers, loaded by the ordinary (system) class loader.
// - bootstrap: the Recorder class, built into a separate jarprobe-boot.jar and added to the bootstrap classpath
//   when the agent starts, so that instrumented JDK classes
//   (loaded by the bootstrap loader) can call it.

val bootstrapSourceSet = sourceSets.create("bootstrap")
val asmVersion = providers.gradleProperty("asmVersion").get()

dependencies {
    implementation("org.ow2.asm:asm:$asmVersion")
    implementation("org.ow2.asm:asm-tree:$asmVersion")
    // Recorder is needed by main only for compilation: at runtime it comes from the bootstrap classpath.
    compileOnly(bootstrapSourceSet.output)

    // core is not needed by the agent at runtime (Recorder writes JSON without dependencies), while the tests
    // use it to check that the agent output reads back as core findings.
    testImplementation(project(":core"))
    testImplementation(bootstrapSourceSet.output)
}

val bootstrapJar = tasks.register<Jar>("bootstrapJar") {
    group = "build"
    description = "Собирает минимальный jar класса-рекордера для bootstrap classpath"
    archiveBaseName.set("jarprobe-boot")
    archiveVersion.set("")
    from(bootstrapSourceSet.output)
}

tasks.named<Jar>("jar") {
    dependsOn(bootstrapJar)
    archiveBaseName.set("agent")
    archiveVersion.set("")
    from(bootstrapJar.flatMap { it.archiveFile }) {
        into("boot")
    }
    // java -javaagent sees only agent.jar itself, without the dependencies Gradle resolves
    // at build time. So the ASM classes are embedded straight into agent.jar (a simple fat jar).
    from({
        configurations.runtimeClasspath.get().filter { it.exists() }.map { if (it.isDirectory) it else zipTree(it) }
    }) {
        exclude("META-INF/MANIFEST.MF", "META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA", "module-info.class")
    }
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    manifest {
        attributes(
            "Premain-Class" to "io.github.elarnn.jarprobe.agent.JarProbeAgent",
            "Agent-Class" to "io.github.elarnn.jarprobe.agent.JarProbeAgent",
            "Can-Retransform-Classes" to "true",
        )
    }
    // -javaagent puts agent.jar on the system classpath, next to the classpath of the server under test. Fabric Loader
    // refuses to start when it finds a second org.objectweb.asm there ("duplicate ASM classes found on classpath"),
    // so the ASM inside agent.jar lives in a package of its own.
    doLast { relocateAsm(archiveFile.get().asFile) }
}

// The new package name is exactly as long as the old one (17 characters): the class files are renamed by replacing
// the text in the constant pool, and no length in them changes. Both the slash form (class names, descriptors) and
// the dotted form (names in strings) are replaced; the agent's own classes are rewritten the same way, so they
// keep calling the relocated ASM.
fun relocateAsm(jar: File) {
    val from = "org/objectweb/asm"
    val to = "jprobe/shaded/asm"
    require(from.length == to.length)
    fun relocate(text: String) = text.replace(from, to).replace(from.replace('/', '.'), to.replace('/', '.'))

    val relocated = File(jar.parentFile, jar.name + ".relocated")
    ZipFile(jar).use { input ->
        ZipOutputStream(relocated.outputStream().buffered()).use { output ->
            for (entry in input.entries().asSequence()) {
                // The empty folders of the old package are not carried over: nothing may be left of it.
                if (entry.isDirectory && (entry.name == "org/" || entry.name.startsWith("org/objectweb"))) continue
                val name = relocate(entry.name)
                output.putNextEntry(ZipEntry(name))
                if (!entry.isDirectory) {
                    val bytes = input.getInputStream(entry).use { it.readBytes() }
                    // ISO-8859-1 maps every byte to one character and back, so binary data survives the round trip.
                    output.write(
                        if (name.endsWith(".class")) relocate(String(bytes, Charsets.ISO_8859_1)).toByteArray(Charsets.ISO_8859_1)
                        else bytes
                    )
                }
                output.closeEntry()
            }
        }
    }
    check(relocated.renameTo(jar) || (jar.delete() && relocated.renameTo(jar))) { "не удалось заменить ${jar.name}" }
}

// Ready-made agent.jar for other modules: cli embeds it into scanner.jar.
configurations.consumable("agentJarElements") {
    outgoing.artifact(tasks.named("jar"))
}

// End-to-end tests run the samples from test-samples under the built agent.jar in a separate JVM.
tasks.test {
    val agentJar = layout.buildDirectory.file("libs/agent.jar").get().asFile
    val samplesDir = rootDir.resolve("test-samples/build/libs")
    dependsOn(tasks.named("jar"), ":test-samples:samplesJars")
    inputs.file(agentJar)
    inputs.dir(samplesDir)
    systemProperty("jarprobe.agentJar", agentJar.absolutePath)
    systemProperty("jarprobe.samplesDir", samplesDir.absolutePath)
}

// Servers of Minecraft 1.18-1.20.4 run on Java 17 (stage 17b): the agent has to load in that JVM too.
// The tests stay on 21: they use core, which the agent does not need at runtime.
listOf("compileJava", "compileBootstrapJava").forEach { name ->
    tasks.named<JavaCompile>(name) {
        options.release.set(17)
    }
}
