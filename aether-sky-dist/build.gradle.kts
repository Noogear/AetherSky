plugins {
    id("com.gradleup.shadow")
}

dependencies {
    implementation(project(":aether-sky-api"))
    implementation(project(":aether-sky-core"))
    implementation(project(":aether-sky-world-fawe"))
    implementation(project(":aether-sky-world-native"))
    implementation(project(":aether-sky-hook-packetevents"))
    implementation(project(":aether-sky-hook-compat"))
    implementation(project(":aether-sky-ui"))
    implementation(project(":aether-sky-ui-dialog"))

    compileOnly(libs.paper.api)
    implementation(libs.hikaricp)
}

tasks.named<Jar>("jar") {
    enabled = false
}

tasks.named<com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar>("shadowJar") {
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
    // Note: com.aether.config is intentionally NOT relocated because AddonContext exposes it in aether-sky-api.
    mergeServiceFiles()
}

val copyBundledAddons by tasks.registering(Copy::class) {
    dependsOn(":addons:AS-skyblock:jar")
    from(project(":addons:AS-skyblock").tasks.named("jar"))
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
