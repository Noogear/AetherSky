plugins {
    `maven-publish`
}

dependencies {
    compileOnlyApi(libs.paper.api)
    api(libs.aether.economy)
    api(libs.aether.database)
    api(libs.aether.config)
    api(libs.aether.text)
    api(libs.aether.dialog)
    api(libs.aether.action)
    api(libs.aether.command)
    api(libs.aether.extension)
}

publishing {
    publications {
        create<MavenPublication>("mavenJava") {
            from(components["java"])
        }
    }
}
