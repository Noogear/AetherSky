dependencies {
    compileOnly(project(":api"))
    compileOnly(libs.aether.gui)
    compileOnly(libs.sparrow.ui)
    compileOnly(libs.paper.api)

    testImplementation(project(":api"))
    testImplementation(project(":plugin"))
    testImplementation(libs.aether.gui)
    testImplementation(libs.sparrow.ui)
    testImplementation(libs.aether.config.yaml)
    testImplementation(libs.paper.api)
}

tasks.named<Jar>("jar") {
    archiveBaseName.set("AS-skyblock")
}
