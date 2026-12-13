plugins {
    id("com.aether.addon")
}

dependencies {
    compileOnly(libs.aether.runtime)
    compileOnly(project(":api"))
    compileOnly(libs.paper.api)
    compileOnly(libs.jetbrains.annotations)
    compileOnly(libs.aether.gui)
    compileOnly(libs.aether.item)
    compileOnly(libs.sparrow.ui) {
        exclude(group = "net.kyori")
        exclude(group = "org.jetbrains")
    }

    testImplementation(libs.aether.runtime)
    testImplementation(project(":api"))
    testImplementation(libs.aether.gui)
    testImplementation(libs.aether.item)
    testImplementation(libs.paper.api)
    testImplementation(libs.sparrow.ui) {
        exclude(group = "net.kyori")
        exclude(group = "org.jetbrains")
    }
    testImplementation(libs.aether.config)
    testImplementation(libs.mockito.core)
    testImplementation(libs.jetbrains.annotations)
    testRuntimeOnly(libs.caffeine)
}

aetherAddon {
    archiveName.set("AS-ui")
}
