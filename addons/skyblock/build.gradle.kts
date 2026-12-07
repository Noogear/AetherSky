plugins {
    `java-library`
}

dependencies {
    compileOnly(libs.aether.runtime)
    testImplementation(libs.aether.runtime)
    testImplementation(libs.aether.world)
    compileOnly(project(":api"))
    compileOnly(project(":addons:ui"))
    compileOnly(libs.paper.api)

    testImplementation(project(":api"))
    testImplementation(project(":plugin"))
    testImplementation(project(":addons:ui"))
    testImplementation(libs.aether.gui)
    testImplementation(libs.aether.config.yaml)
    testImplementation(libs.paper.api)
}

extra["aetherAddonArchiveName"] = "AS-skyblock"

val aetherLibVersion = libs.versions.aetherLib.get()
val addonPackagingScript = listOf(
    rootProject.file(".ci-aetherlib/gradle/aether-addon-packaging.gradle"),
    rootProject.projectDir.resolve("../.ci-aetherlib/gradle/aether-addon-packaging.gradle"),
    rootProject.projectDir.resolve("../AetherLib/gradle/aether-addon-packaging.gradle"),
    file(System.getProperty("user.home")).resolve(".m2/repository/com/aether/aether-bom/$aetherLibVersion/aether-addon-packaging.gradle")
).first { it.isFile }
apply(from = addonPackagingScript)
