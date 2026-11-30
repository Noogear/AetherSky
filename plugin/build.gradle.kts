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

tasks.named<Jar>("jar") {
    archiveBaseName.set("AetherSky")
    archiveClassifier.set("plain")
}

tasks.named<ShadowJar>("shadowJar") {
    archiveBaseName.set("AetherSky")
    archiveClassifier.set("")
    dependencies {
        exclude(dependency("org.yaml:snakeyaml"))
    }
    relocate("net.momirealms.sparrow.ui", "com.aether.sky.libs.sparrow.ui")
    relocate("com.aether.common", "com.aether.sky.libs.aether.common")
    relocate("com.aether.runtime", "com.aether.sky.libs.aether.runtime")
    relocate("com.aether.hook", "com.aether.sky.libs.aether.hook")
    relocate("com.aether.gui", "com.aether.sky.libs.aether.gui")
    relocate("com.aether.hologram", "com.aether.sky.libs.aether.hologram")
    relocate("com.aether.packet", "com.aether.sky.libs.aether.packet")
    relocate("com.zaxxer.hikari", "com.aether.sky.libs.hikari")
    // Note: com.aether.config is intentionally NOT relocated because AddonContext exposes it in api.
    mergeServiceFiles()
}

val copyBundledAddons by tasks.registering(Copy::class) {
    dependsOn(":addons:skyblock:jar")
    from(project(":addons:skyblock").tasks.named("jar"))
    // Stored without a .jar extension so the shadow plugin embeds it verbatim instead of merging its classes.
    rename { "AS-skyblock.addon" }
    into(layout.buildDirectory.dir("generated-bundled-addons/bundled-addons"))
    doFirst {
        delete(layout.buildDirectory.dir("generated-bundled-addons/bundled-addons"))
    }
}

sourceSets.main {
    resources.srcDir(layout.buildDirectory.dir("generated-bundled-addons"))
}

tasks.named("processResources") {
    dependsOn(copyBundledAddons)
}

tasks.named("sourcesJar") {
    dependsOn(copyBundledAddons)
}

tasks.named("build") {
    dependsOn(tasks.named("shadowJar"))
}
