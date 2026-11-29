dependencies {
    api(project(":aether-sky-api"))
    api(libs.aether.config.yaml)
    implementation(libs.aether.common)
    implementation(libs.aether.runtime)
    compileOnly(libs.fastutil)
    compileOnly(libs.paper.api)
    compileOnly(libs.hikaricp)

    testImplementation(libs.fastutil)
    testImplementation(libs.paper.api)
    testImplementation(libs.hikaricp)
    testImplementation(libs.sqlite.jdbc)
}
