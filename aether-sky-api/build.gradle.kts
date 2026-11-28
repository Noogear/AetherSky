plugins {
    `maven-publish`
}

dependencies {
    compileOnlyApi(libs.paper.api)
    api(libs.aether.config.core)
    api(libs.aether.config.paper)
}

publishing {
    publications {
        create<MavenPublication>("mavenJava") {
            from(components["java"])
        }
    }
}
