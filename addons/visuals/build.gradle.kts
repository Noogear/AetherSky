plugins {
    id("com.aether.addon")
}

dependencies {
    compileOnly(project(":api"))
    compileOnly(libs.paper.api)
    compileOnly(libs.packetevents.spigot)
    compileOnly(libs.fastutil)
    compileOnly(libs.caffeine)
    compileOnly(libs.aether.packet)
    compileOnly(libs.aether.runtime)
    compileOnly(libs.aether.text)
    compileOnly(libs.jetbrains.annotations)

    testImplementation(project(":api"))
    testImplementation(libs.paper.api)
    testImplementation(libs.packetevents.spigot)
    testImplementation(libs.fastutil)
    testImplementation(libs.aether.packet)
    testImplementation(libs.aether.runtime)
    testImplementation(libs.aether.text)
    testImplementation(libs.aether.config)
    testImplementation(libs.mockito.core)
    testImplementation(libs.jetbrains.annotations)
    testRuntimeOnly(libs.caffeine)
}

aetherAddon {
    archiveName.set("AS-visuals")
}
