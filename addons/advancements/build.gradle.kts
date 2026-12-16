plugins {
    id("com.aether.addon")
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
    compileOnly(libs.aether.objective)
    compileOnly(libs.aether.advancement)
    compileOnly(libs.aether.quests.api)
    compileOnly(libs.paper.api)
    compileOnly(libs.jetbrains.annotations)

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
    testImplementation(libs.aether.objective)
    testImplementation(libs.aether.advancement)
    testImplementation(libs.aether.quests.api)
    testImplementation(libs.packetevents.spigot)
    testImplementation(libs.paper.api)
    testImplementation(libs.sqlite.jdbc)
    testImplementation(libs.mockito.core)
    testImplementation(libs.jetbrains.annotations)
    testRuntimeOnly(libs.caffeine)
}

aetherAddon {
    archiveName.set("AS-advancements")
}
