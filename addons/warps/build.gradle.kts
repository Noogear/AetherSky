plugins {
    id("com.aether.addon")
}

dependencies {
    annotationProcessor(libs.aether.database.apt)
    compileOnly(project(":api"))
    compileOnly(project(":addons:ui"))
    compileOnly(libs.paper.api)
    compileOnly(libs.aether.runtime)
    compileOnly(libs.aether.gui)
    compileOnly(libs.aether.database)
    compileOnly(libs.jetbrains.annotations)

    testImplementation(project(":api"))
    testImplementation(project(":addons:ui"))
    testImplementation(libs.paper.api)
    testImplementation(libs.sqlite.jdbc)
    testImplementation(libs.hikaricp) { exclude(group = "org.slf4j", module = "slf4j-api") }
    testImplementation(libs.aether.runtime)
    testImplementation(libs.aether.gui)
    testImplementation(libs.aether.database)
    testImplementation(libs.aether.config)
    testImplementation(libs.mockito.core)
    testImplementation(libs.jetbrains.annotations)
    testRuntimeOnly(libs.caffeine)
}

aetherAddon {
    archiveName.set("AS-warps")
}
