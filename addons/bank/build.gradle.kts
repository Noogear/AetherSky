plugins {
    `java-library`
}

dependencies {
    annotationProcessor("com.aether:aether-database-apt:${libs.versions.aetherLib.get()}")
    compileOnly(project(":api"))
    compileOnly(libs.aether.common)
    compileOnly(libs.aether.runtime)
    compileOnly(libs.aether.config.yaml)
    compileOnly(libs.aether.database)
    compileOnly(project(":addons:ui"))
    compileOnly(libs.paper.api)

    testImplementation(project(":api"))
    testImplementation(project(":addons:ui"))
    testImplementation(libs.aether.common)
    testImplementation(libs.aether.runtime)
    testImplementation(libs.aether.database)
    testImplementation(libs.aether.hook)
    testImplementation(libs.aether.config.yaml)
    testImplementation(libs.paper.api)
    testImplementation(libs.sqlite.jdbc)
    testImplementation(libs.hikaricp) {
        exclude(group = "org.slf4j", module = "slf4j-api")
    }
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.mockito.core)
}

extra["aetherAddonArchiveName"] = "AS-bank"

val aetherLibVersion = libs.versions.aetherLib.get()
val addonPackagingScript = listOf(
    rootProject.file(".ci-aetherlib/gradle/aether-addon-packaging.gradle"),
    rootProject.projectDir.resolve("../.ci-aetherlib/gradle/aether-addon-packaging.gradle"),
    rootProject.projectDir.resolve("../AetherLib/gradle/aether-addon-packaging.gradle"),
    file(System.getProperty("user.home")).resolve(".m2/repository/com/aether/aether-bom/$aetherLibVersion/aether-addon-packaging.gradle")
).first { it.isFile }
apply(from = addonPackagingScript)
