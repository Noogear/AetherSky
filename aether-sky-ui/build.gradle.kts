dependencies {
    compileOnly(project(":aether-sky-api"))
    compileOnly(libs.paper.api)
    implementation(libs.sparrow.ui)
    testImplementation(project(":aether-sky-api"))
    testImplementation(libs.paper.api)
    testImplementation(libs.aether.config.yaml)
}
