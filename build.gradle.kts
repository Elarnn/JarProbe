allprojects {
    group = "io.github.elarnn"
    version = "1.0.0"

    repositories {
        mavenCentral()
    }
}

subprojects {
    apply(plugin = "java")

    extensions.configure<JavaPluginExtension> {
        toolchain {
            languageVersion.set(JavaLanguageVersion.of(21))
        }
    }

    dependencies {
        "testImplementation"(platform("org.junit:junit-bom:6.0.0"))
        "testImplementation"("org.junit.jupiter:junit-jupiter")
        "testRuntimeOnly"("org.junit.platform:junit-platform-launcher")
    }

    tasks.withType<JavaCompile> {
        options.encoding = "UTF-8"
    }

    // Every shipped jar carries the JarProbe license and the licenses of the libraries packed into it. The names do
    // not clash with the META-INF/LICENSE and NOTICE that Jackson brings along.
    if (name != "test-samples") {
        tasks.withType<Jar> {
            from(rootProject.file("LICENSE")) {
                into("META-INF")
                rename { "JarProbe-LICENSE" }
            }
            from(rootProject.file("THIRD-PARTY-NOTICES")) {
                into("META-INF")
            }
            from(rootProject.file("licenses")) {
                into("META-INF/licenses")
            }
        }
    }

    tasks.withType<Test> {
        useJUnitPlatform()
        // The program speaks English by default; the tests check the texts in Russian, and English separately.
        systemProperty("jarprobe.lang", "ru")
    }
}
