dependencies {
    compileOnly(project(":aether-sky-api"))
    compileOnly(libs.paper.api)

    testImplementation(project(":aether-sky-api"))
    testImplementation(libs.paper.api)
}
