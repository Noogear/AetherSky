plugins {
    id("com.aether.addon")
}

dependencies {
    compileOnly(project(":api"))
    compileOnly(project(":addons:ui"))
    compileOnly(libs.paper.api)
    compileOnly(libs.bluemap.api)
    compileOnly(libs.jetbrains.annotations)

    testImplementation(project(":api"))
    testImplementation(libs.paper.api)
    testImplementation(libs.bluemap.api)
    testImplementation(libs.aether.config)
    testImplementation(libs.mockito.core)
    testImplementation(libs.jetbrains.annotations)
    testRuntimeOnly(libs.caffeine)
}

aetherAddon {
    archiveName.set("AS-maps")
}
