plugins {
    id("com.aether.library")
}

dependencies {
    compileOnlyApi(libs.paper.api)
    compileOnly(libs.jetbrains.annotations)
    api(libs.aether.runtime)
    api(libs.aether.economy)
    api(libs.aether.database)
    api(libs.aether.config)
    api(libs.aether.text)
    api(libs.aether.dialog)
    api(libs.aether.action)
    api(libs.aether.command)
    api(libs.aether.extension)

    testImplementation(libs.jetbrains.annotations)
    testImplementation(libs.mockito.core)
    testRuntimeOnly(libs.caffeine)
}
