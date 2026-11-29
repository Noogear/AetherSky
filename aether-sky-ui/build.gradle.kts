dependencies {
    compileOnly(project(":aether-sky-api"))
    compileOnly(libs.paper.api)
    implementation(libs.aether.gui)
    testImplementation(project(":aether-sky-api"))
    testImplementation(libs.paper.api)
    testImplementation(libs.aether.config.yaml)
}
