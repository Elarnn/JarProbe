// Static bytecode analysis on ASM.
val asmVersion = providers.gradleProperty("asmVersion").get()
val jacksonVersion = providers.gradleProperty("jacksonVersion").get()

dependencies {
    implementation(project(":core"))
    implementation("org.ow2.asm:asm:$asmVersion")
    implementation("org.ow2.asm:asm-tree:$asmVersion")
    implementation("org.ow2.asm:asm-analysis:$asmVersion")
    // fabric.mod.json and mixin configs are JSON.
    implementation("com.fasterxml.jackson.core:jackson-databind:$jacksonVersion")
}

// The tests run the scanner over the built samples from test-samples.
tasks.test {
    val samplesDir = rootDir.resolve("test-samples/build/libs")
    dependsOn(":test-samples:samplesJars")
    inputs.dir(samplesDir)
    systemProperty("jarprobe.samplesDir", samplesDir.absolutePath)
}
