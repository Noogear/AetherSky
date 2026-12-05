import com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar

plugins {
    id("com.gradleup.shadow")
}

dependencies {
    api(project(":api"))
    implementation(libs.aether.config.yaml)
    implementation(libs.aether.hook)
    implementation(libs.aether.item)
    implementation(libs.aether.common)
    implementation(libs.aether.loop)
    implementation(libs.aether.runtime)
    implementation(libs.aether.database)
    implementation(libs.hikaricp) {
        exclude(group = "org.slf4j", module = "slf4j-api")
    }
    implementation(libs.aether.protection) {
        isTransitive = false
    }

    compileOnly(libs.fastutil)
    compileOnly(libs.paper.api)
    compileOnly(libs.fawe.core)
    compileOnly(libs.fawe.bukkit)

    testImplementation(libs.fastutil)
    testImplementation(libs.paper.api)
    testImplementation(libs.sqlite.jdbc)
    listOf("bank", "biomes", "blueprints", "chat", "limits", "perks", "ui", "visuals", "warps").forEach {
        testImplementation(project(":addons:$it"))
    }
}

tasks.named<Test>("test") {
    inputs.files(rootProject.fileTree("addons") {
        include("*/src/main/java/**/*.java", "*/src/main/resources/lang/*.yml")
    }).withPathSensitivity(PathSensitivity.RELATIVE)
}

tasks.named<ProcessResources>("processResources") {
    filteringCharset = "UTF-8"
    val props = mapOf("version" to project.version.toString())
    inputs.properties(props)
    filesMatching("paper-plugin.yml") {
        expand(props)
    }
}

extra["aetherPluginName"] = "AetherSky"
extra["aetherRelocatePrefix"] = "com.aether.sky"
extra["aetherMainClass"] = "com.aether.sky.dist.AetherSkyPlugin"
extra["aetherLoaderClass"] = "com.aether.sky.dist.AetherSkyLoader"
extra["aetherLoaderExclude"] = "com/aether/sky/dist/AetherSkyLoader*"
extra["aetherRelocatePackages"] = listOf("common", "loop", "runtime", "database", "hook", "protection")
extra["aetherIncludeSparrow"] = false
extra["aetherSlimProjects"] = listOf(":api")
extra["aetherMergeServiceFiles"] = true

val dualPackagingScript = listOf(
    rootProject.projectDir.resolve(".ci-aetherlib/gradle/aether-dual-packaging.gradle"),
    rootProject.projectDir.parentFile.resolve("AetherLib/gradle/aether-dual-packaging.gradle"),
    file(System.getProperty("user.home")).resolve(".m2/repository/com/aether/aether-bom/1.0.0-SNAPSHOT/aether-dual-packaging.gradle")
).firstOrNull { it.exists() }
    ?: error("Cannot locate aether-dual-packaging.gradle in .ci-aetherlib, ../AetherLib, or mavenLocal")
apply(from = dualPackagingScript)
