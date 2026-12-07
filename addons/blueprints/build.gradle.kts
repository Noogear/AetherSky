plugins {
    `java-library`
}

dependencies {
    compileOnly(libs.aether.item)
    testImplementation(libs.aether.item)
    compileOnly(libs.aether.runtime)
    testImplementation(libs.aether.runtime)
    compileOnly(project(":api"))
    compileOnly(project(":addons:ui"))
    compileOnly(libs.paper.api)

    testImplementation(project(":api"))
    testImplementation(project(":addons:ui"))
    testImplementation(libs.paper.api)
    testImplementation(libs.aether.config.yaml)
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.mockito.core)
}

extra["aetherAddonArchiveName"] = "AS-blueprints"

val aetherLibVersion = libs.versions.aetherLib.get()
val addonPackagingScript = listOf(
    rootProject.file(".ci-aetherlib/gradle/aether-addon-packaging.gradle"),
    rootProject.projectDir.resolve("../.ci-aetherlib/gradle/aether-addon-packaging.gradle"),
    rootProject.projectDir.resolve("../AetherLib/gradle/aether-addon-packaging.gradle"),
    file(System.getProperty("user.home")).resolve(".m2/repository/com/aether/aether-bom/$aetherLibVersion/aether-addon-packaging.gradle")
).first { it.isFile }
apply(from = addonPackagingScript)
