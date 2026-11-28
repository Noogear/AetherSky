dependencies {
    compileOnly(project(":aether-sky-api"))
    compileOnly(libs.paper.api)

    testImplementation(project(":aether-sky-api"))
    testImplementation(project(":aether-sky-world-native"))
    testImplementation(libs.aether.config.yaml)
    testImplementation(libs.paper.api)
}

tasks.named<Jar>("jar") {
    archiveBaseName.set("addon-classic-skyblock")
}
