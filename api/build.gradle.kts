plugins {
    `maven-publish`
}

dependencies {
    compileOnlyApi(libs.paper.api)
    api(libs.aether.economy)
    api(libs.aether.database)
    api(libs.aether.config.core)
    api(libs.aether.config.paper)
    api(libs.aether.text)
    api(libs.aether.prompt)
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
