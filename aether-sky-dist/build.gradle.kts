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
    compileOnly(libs.hikaricp)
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
    // Note: com.aether.config is intentionally NOT relocated because AddonContext exposes it in aether-sky-api.
    mergeServiceFiles()
}

tasks.named("build") {
    dependsOn(tasks.named("shadowJar"))
}
