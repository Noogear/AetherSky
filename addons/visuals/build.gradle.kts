plugins {
    `java-library`
}

dependencies {
    compileOnly(project(":api"))
    compileOnly(libs.paper.api)
    compileOnly(libs.packetevents.spigot)
    compileOnly(libs.fastutil)
    implementation(libs.aether.hologram) {
        isTransitive = false
    }
    compileOnly(libs.aether.packet) {
        isTransitive = false
    }
    compileOnly(libs.aether.loop) {
        isTransitive = false
    }
    compileOnly(libs.aether.runtime) {
        isTransitive = false
    }
    compileOnly(libs.aether.common) {
        isTransitive = false
    }
    compileOnly(libs.aether.hook) {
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

val aetherLibVersion = libs.versions.aetherLib.get()
val addonPackagingScript = listOf(
    rootProject.file(".ci-aetherlib/gradle/aether-addon-packaging.gradle"),
    rootProject.projectDir.resolve("../.ci-aetherlib/gradle/aether-addon-packaging.gradle"),
    rootProject.projectDir.resolve("../AetherLib/gradle/aether-addon-packaging.gradle"),
    file(System.getProperty("user.home")).resolve(".m2/repository/com/aether/aether-bom/$aetherLibVersion/aether-addon-packaging.gradle")
).first { it.isFile }
apply(from = addonPackagingScript)
