plugins {
    `java-library`
    id("com.gradleup.shadow")
}

dependencies {
    compileOnly(project(":api"))
    compileOnly(libs.paper.api)
    compileOnly(libs.packetevents.spigot)
    compileOnly(libs.fastutil)
    implementation(libs.aether.hologram) {
        isTransitive = false
    }
    implementation(libs.aether.packet) {
        isTransitive = false
    }
    implementation(libs.aether.loop) {
        isTransitive = false
    }
    implementation(libs.aether.runtime) {
        isTransitive = false
    }
    implementation(libs.aether.common) {
        isTransitive = false
    }
    implementation(libs.aether.hook) {
        isTransitive = false
    }

    testImplementation(project(":api"))
    testImplementation(libs.paper.api)
    testImplementation(libs.packetevents.spigot)
    testImplementation(libs.fastutil)
    testImplementation(libs.aether.hologram)
    testImplementation(libs.aether.packet)
    testImplementation(libs.aether.loop)
    testImplementation(libs.aether.runtime)
    testImplementation(libs.aether.common)
    testImplementation(libs.aether.hook)
    testImplementation(libs.aether.config.yaml)
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.mockito.core)
}

extra["aetherAddonArchiveName"] = "AS-visuals"
extra["aetherAddonIncludeRuntime"] = true
extra["aetherAddonRelocatePrefix"] = "com.aether.sky.addon.visuals.libs"
extra["aetherAddonRelocateMap"] = mapOf(
    "com.aether.common" to "common",
    "com.aether.loop" to "loop",
    "com.aether.runtime" to "runtime",
    "com.aether.hook" to "hook",
    "com.aether.packet" to "packet",
    "com.aether.hologram" to "hologram"
)

val addonPackagingScript = rootProject.projectDir.parentFile.resolve("AetherLib/gradle/aether-addon-packaging.gradle")
    .takeIf { it.exists() }
    ?: file("${System.getProperty("user.home")}/.m2/repository/com/aether/aether-bom/1.0.0-SNAPSHOT/aether-addon-packaging.gradle")
apply(from = addonPackagingScript)
