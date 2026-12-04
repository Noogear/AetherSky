plugins {
    `java-library`
    id("com.gradleup.shadow")
}

dependencies {
    compileOnly(project(":api"))
    compileOnly(libs.paper.api)
    implementation(libs.aether.hook) {
        isTransitive = false
    }

    testImplementation(project(":api"))
    testImplementation(libs.paper.api)
    testImplementation(libs.aether.hook)
    testImplementation(libs.aether.config.yaml)
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.mockito.core)
}

extra["aetherAddonArchiveName"] = "AS-economy"
extra["aetherAddonIncludeRuntime"] = true
extra["aetherAddonRelocatePrefix"] = "com.aether.sky.addon.economy.libs"
extra["aetherAddonRelocateMap"] = mapOf(
    "com.aether.hook" to "hook"
)

val addonPackagingScript = rootProject.projectDir.parentFile.resolve("AetherLib/gradle/aether-addon-packaging.gradle")
    .takeIf { it.exists() }
    ?: file("${System.getProperty("user.home")}/.m2/repository/com/aether/aether-bom/1.0.0-SNAPSHOT/aether-addon-packaging.gradle")
apply(from = addonPackagingScript)
