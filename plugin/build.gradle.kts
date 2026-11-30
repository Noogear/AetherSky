import com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar

plugins {
    id("com.gradleup.shadow")
}

dependencies {
    api(project(":api"))
    api(libs.aether.config.yaml)
    api(libs.aether.hook)
    implementation(libs.aether.common)
    implementation(libs.aether.runtime)
    implementation(libs.aether.database)
    implementation(libs.aether.gui)
    implementation(libs.aether.hologram)
    implementation(libs.hikaricp)

    compileOnly(libs.fastutil)
    compileOnly(libs.paper.api.dialog)
    compileOnly(libs.fawe.core)
    compileOnly(libs.fawe.bukkit)
    compileOnly(libs.packetevents.spigot)
    compileOnly(libs.placeholderapi)
    compileOnly(libs.vault.api) {
        isTransitive = false
    }
    compileOnly(libs.worldguard.bukkit) {
        isTransitive = false
    }
    compileOnly("com.sk89q.worldguard:worldguard-core:7.0.12") {
        isTransitive = false
    }
    compileOnly(libs.bluemap.api)

    testImplementation(libs.fastutil)
    testImplementation(libs.paper.api.dialog)
    testImplementation(libs.hikaricp)
    testImplementation(libs.sqlite.jdbc)
}

val copyBundledAddons by tasks.registering(Copy::class) {
    dependsOn(":addons:skyblock:jar")
    from(project(":addons:skyblock").tasks.named("jar"))
    rename { "AS-skyblock.addon" }
    into(layout.buildDirectory.dir("generated-bundled-addons/bundled-addons"))
    doFirst {
        delete(layout.buildDirectory.dir("generated-bundled-addons/bundled-addons"))
    }
}

sourceSets.main {
    resources.srcDir(layout.buildDirectory.dir("generated-bundled-addons"))
}

tasks.named<ProcessResources>("processResources") {
    dependsOn(copyBundledAddons)
    filteringCharset = "UTF-8"
    val props = mapOf("version" to project.version.toString())
    inputs.properties(props)
    filesMatching("paper-plugin.yml") {
        expand(props)
    }
}

tasks.named("sourcesJar") {
    dependsOn(copyBundledAddons)
}

extra["aetherPluginName"] = "AetherSky"
extra["aetherRelocatePrefix"] = "com.aether.sky"
extra["aetherMainClass"] = "com.aether.sky.dist.AetherSkyPlugin"
extra["aetherLoaderClass"] = "com.aether.sky.dist.AetherSkyLoader"
extra["aetherLoaderExclude"] = "com/aether/sky/dist/AetherSkyLoader*"
extra["aetherRelocatePackages"] = listOf("common", "runtime", "database", "hook", "gui", "hologram", "packet")
extra["aetherIncludeSparrow"] = true
extra["aetherSlimProjects"] = listOf(":api")
extra["aetherMergeServiceFiles"] = true

val dualPackagingScript = listOf(
    rootProject.projectDir.resolve(".ci-aetherlib/gradle/aether-dual-packaging.gradle"),
    rootProject.projectDir.parentFile.resolve("AetherLib/gradle/aether-dual-packaging.gradle"),
    file(System.getProperty("user.home")).resolve(".m2/repository/com/aether/aether-bom/1.0.0-SNAPSHOT/aether-dual-packaging.gradle")
).firstOrNull { it.exists() }
    ?: error("Cannot locate aether-dual-packaging.gradle in .ci-aetherlib, ../AetherLib, or mavenLocal")
apply(from = dualPackagingScript)
