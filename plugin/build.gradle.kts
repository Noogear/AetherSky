plugins {
    id("com.aether.plugin")
}

dependencies {
    annotationProcessor(libs.aether.database.apt)
    compileOnly(project(":api"))
    compileOnly(platform(libs.aether.bom))
    compileOnly(libs.aether.kernel)
    compileOnly(libs.aether.config)
    compileOnly(libs.aether.text)
    compileOnly(libs.aether.item)
    compileOnly(libs.aether.runtime)
    compileOnly(libs.aether.world)
    compileOnly(libs.aether.packet)
    compileOnly(libs.aether.database)
    compileOnly(libs.aether.protection)
    compileOnly(libs.hikaricp) { exclude(group = "org.slf4j", module = "slf4j-api") }
    compileOnly(libs.fastutil)
    compileOnly(libs.jedis)
    compileOnly(libs.paper.api)
    compileOnly(libs.jetbrains.annotations)
    compileOnly(libs.caffeine)

    testImplementation(project(":api"))
    testImplementation(platform(libs.aether.bom))
    testImplementation(libs.aether.kernel)
    testImplementation(libs.aether.config)
    testImplementation(libs.aether.text)
    testImplementation(libs.aether.item)
    testImplementation(libs.aether.runtime)
    testImplementation(libs.aether.world)
    testImplementation(libs.aether.packet)
    testImplementation(libs.aether.database)
    testImplementation(libs.aether.protection)
    testImplementation(libs.jedis)
    testImplementation(libs.fastutil)
    testImplementation(libs.paper.api)
    testImplementation(libs.hikaricp)
    testImplementation(libs.sqlite.jdbc)
    testImplementation(libs.jetbrains.annotations)
    testImplementation(libs.mockito.core)
    testImplementation(libs.caffeine)
    listOf("bank", "biomes", "blueprints", "chat", "perks", "ui", "visuals", "warps").forEach {
        testImplementation(project(":addons:$it"))
    }
}

tasks.named<Test>("test") {
    inputs.files(rootProject.fileTree("addons") {
        include("*/src/main/java/**/*.java", "*/src/main/resources/lang/*.yml")
    }).withPathSensitivity(PathSensitivity.RELATIVE)
}

aetherPlugin {
    pluginName.set("AetherSky")
    bundleProjects.set(listOf(":api"))
}
