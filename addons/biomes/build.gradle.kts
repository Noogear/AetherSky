plugins {
    `java-library`
    id("com.gradleup.shadow")
}

dependencies {
    compileOnly(project(":api"))
    compileOnly(project(":addons:ui"))
    compileOnly(libs.paper.api)
    compileOnly(libs.fawe.core)
    compileOnly(libs.fawe.bukkit)

    testImplementation(project(":api"))
    testImplementation(project(":addons:ui"))
    testImplementation(libs.aether.gui)
    testImplementation(libs.paper.api)
    testImplementation(libs.fawe.core)
    testImplementation(libs.fawe.bukkit)
    testImplementation(libs.aether.config.yaml)
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.mockito.core)
}

extra["aetherAddonArchiveName"] = "AS-biomes"
extra["aetherAddonIncludeRuntime"] = false

val addonPackagingScript = rootProject.projectDir.parentFile.resolve("AetherLib/gradle/aether-addon-packaging.gradle")
    .takeIf { it.exists() }
    ?: file("${System.getProperty("user.home")}/.m2/repository/com/aether/aether-bom/1.0.0-SNAPSHOT/aether-addon-packaging.gradle")
apply(from = addonPackagingScript)
