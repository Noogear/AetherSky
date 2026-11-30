dependencies {
    compileOnly(project(":api"))
    compileOnly(libs.paper.api)

    testImplementation(project(":api"))
    testImplementation(project(":plugin"))
    testImplementation(libs.aether.config.yaml)
    testImplementation(libs.paper.api)
}

tasks.named<Jar>("jar") {
    archiveBaseName.set("AS-skyblock")
}
