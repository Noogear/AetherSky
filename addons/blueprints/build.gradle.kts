plugins {
    id("com.aether.addon")
}

dependencies {
    compileOnly(libs.aether.item)
    compileOnly(libs.aether.runtime)
    compileOnly(project(":api"))
    compileOnly(project(":addons:ui"))
    compileOnly(libs.paper.api)
    compileOnly(libs.fastutil)
    compileOnly(libs.jetbrains.annotations)

    testImplementation(libs.aether.item)
    testImplementation(libs.aether.runtime)
    testImplementation(project(":api"))
    testImplementation(project(":addons:ui"))
    testImplementation(libs.paper.api)
    testImplementation(libs.fastutil)
    testImplementation(libs.aether.config)
    testImplementation(libs.mockito.core)
    testImplementation(libs.jetbrains.annotations)
    testRuntimeOnly(libs.caffeine)
}

aetherAddon {
    archiveName.set("AS-blueprints")
}
