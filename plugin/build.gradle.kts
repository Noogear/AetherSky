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

tasks.named<Jar>("jar") {
    archiveBaseName.set("AetherSky")
    archiveClassifier.set("plain")
}

tasks.named<ShadowJar>("shadowJar") {
    archiveBaseName.set("AetherSky")
    archiveClassifier.set("full")
    exclude("com/aether/sky/dist/AetherSkyLoader*")
    exclude("META-INF/maven/**")
    exclude("META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA", "module-info.class")
    dependencies {
        exclude(dependency("org.yaml:snakeyaml"))
    }
    relocate("net.momirealms.sparrow.ui", "com.aether.sky.libs.sparrow.ui")
    relocate("com.aether.common", "com.aether.sky.libs.aether.common")
    relocate("com.aether.runtime", "com.aether.sky.libs.aether.runtime")
    relocate("com.aether.database", "com.aether.sky.libs.aether.database")
    relocate("com.aether.hook", "com.aether.sky.libs.aether.hook")
    relocate("com.aether.gui", "com.aether.sky.libs.aether.gui")
    relocate("com.aether.hologram", "com.aether.sky.libs.aether.hologram")
    relocate("com.aether.packet", "com.aether.sky.libs.aether.packet")
    relocate("com.zaxxer.hikari", "com.aether.sky.libs.hikari")
    mergeServiceFiles()
}

val generateSlimResources = tasks.register("generateSlimResources") {
    val inputYml = file("src/main/resources/paper-plugin.yml")
    val outDir = layout.buildDirectory.dir("generated/slim-resources")
    val ver = project.version.toString()
    inputs.file(inputYml)
    inputs.property("version", ver)
    outputs.dir(outDir)
    doLast {
        val targetDir = outDir.get().asFile
        targetDir.mkdirs()
        val content = inputYml.readText(Charsets.UTF_8)
            .replace("\${version}", ver)
            .replace(
                "main: com.aether.sky.dist.AetherSkyPlugin",
                "main: com.aether.sky.dist.AetherSkyPlugin\nloader: com.aether.sky.dist.AetherSkyLoader"
            )
        targetDir.resolve("paper-plugin.yml").writeText(content, Charsets.UTF_8)
    }
}

val slimShadowJar = tasks.register<ShadowJar>("slimShadowJar") {
    dependsOn(generateSlimResources, copyBundledAddons, tasks.named("classes"))
    archiveBaseName.set("AetherSky")
    archiveClassifier.set("slim")
    from(sourceSets.main.get().output) {
        exclude("paper-plugin.yml")
    }
    from(generateSlimResources)
    configurations = listOf(project.configurations.runtimeClasspath.get())
    exclude("META-INF/maven/**")
    exclude("META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA", "module-info.class")
    dependencies {
        include(project(":api"))
        include(dependency("com.aether:.*"))
        include(dependency("net.momirealms:sparrow-ui:.*"))
        exclude(dependency("org.yaml:snakeyaml"))
    }
    relocate("net.momirealms.sparrow.ui", "com.aether.sky.libs.sparrow.ui")
    relocate("com.aether.common", "com.aether.sky.libs.aether.common")
    relocate("com.aether.runtime", "com.aether.sky.libs.aether.runtime")
    relocate("com.aether.database", "com.aether.sky.libs.aether.database")
    relocate("com.aether.hook", "com.aether.sky.libs.aether.hook")
    relocate("com.aether.gui", "com.aether.sky.libs.aether.gui")
    relocate("com.aether.hologram", "com.aether.sky.libs.aether.hologram")
    relocate("com.aether.packet", "com.aether.sky.libs.aether.packet")
    mergeServiceFiles()
}

tasks.named("build") {
    dependsOn(tasks.named("shadowJar"), slimShadowJar)
}
