plugins {
    id("com.aether.addon")
}

dependencies {
    compileOnly(libs.aether.runtime)
    compileOnly(project(":api"))
    compileOnly(project(":addons:ui"))
    compileOnly(libs.paper.api)
    compileOnly(libs.jetbrains.annotations)

    testImplementation(libs.aether.runtime)
    testImplementation(libs.aether.world)
    testImplementation(project(":api"))
    testImplementation(project(":plugin"))
    testImplementation(project(":addons:ui"))
    testImplementation(libs.aether.gui)
    testImplementation(libs.aether.config)
    testImplementation(libs.paper.api)
    testImplementation(libs.mockito.core)
    testImplementation(libs.jetbrains.annotations)
    testRuntimeOnly(libs.caffeine)
}

aetherAddon {
    archiveName.set("AS-skyblock")
}
