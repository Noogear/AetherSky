plugins {
    `java-library`
}

dependencies {
    compileOnly(project(":api"))
    compileOnly(project(":addons:ui"))
    compileOnly(project(":addons:biomes"))
    compileOnly(libs.aether.runtime)
    compileOnly(libs.aether.config)
    compileOnly(libs.aether.text)
    compileOnly(libs.aether.item)
    compileOnly(libs.aether.action)
    compileOnly(libs.aether.economy)
    compileOnly(libs.aether.trigger)
    compileOnly(libs.aether.advancement)
    compileOnly("com.aether.quests:api:0.1.0")
    compileOnly(libs.paper.api)

    testImplementation(project(":api"))
    testImplementation(project(":addons:biomes"))
    testImplementation(libs.aether.runtime)
    testImplementation(libs.aether.database)
    testImplementation(libs.aether.text)
    testImplementation(libs.aether.config)
    testImplementation(libs.aether.item)
    testImplementation(libs.aether.action)
    testImplementation(libs.aether.economy)
    testImplementation(libs.aether.trigger)
    testImplementation(libs.aether.advancement)
    testImplementation("com.aether.quests:api:0.1.0")
    testImplementation(libs.packetevents.spigot)
    testImplementation(libs.paper.api)
    testImplementation(libs.sqlite.jdbc)
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.mockito.core)
}

extra["aetherAddonArchiveName"] = "AS-advancements"

val aetherLibVersion = libs.versions.aetherLib.get()
val addonPackagingScript = listOf(
    rootProject.file(".ci-aetherlib/gradle/aether-addon-packaging.gradle"),
    rootProject.projectDir.resolve("../.ci-aetherlib/gradle/aether-addon-packaging.gradle"),
    rootProject.projectDir.resolve("../AetherLib/gradle/aether-addon-packaging.gradle"),
    file(System.getProperty("user.home")).resolve(".m2/repository/com/aether/aether-bom/$aetherLibVersion/aether-addon-packaging.gradle")
).first { it.isFile }
apply(from = addonPackagingScript)
