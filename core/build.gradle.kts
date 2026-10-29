// The shared findings model and types used by all the other modules.
val jacksonVersion = providers.gradleProperty("jacksonVersion").get()

dependencies {
    implementation("com.fasterxml.jackson.core:jackson-databind:$jacksonVersion")
}
