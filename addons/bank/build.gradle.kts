plugins {
    `java-library`
    id("com.gradleup.shadow")
}

val vaultApi by sourceSets.creating

dependencies {
    add(vaultApi.compileOnlyConfigurationName, libs.paper.api)
    compileOnly(vaultApi.output)
    testImplementation(vaultApi.output)
    compileOnly(project(":api"))
    compileOnly(libs.aether.common)
    compileOnly(libs.aether.config.yaml)
    testImplementation(libs.aether.common)
    compileOnly(project(":addons:ui"))
    compileOnly(libs.paper.api)

    testImplementation(project(":api"))
    testImplementation(project(":addons:ui"))
    testImplementation(libs.paper.api)
    testImplementation(libs.sqlite.jdbc)
    testImplementation(libs.hikaricp) {
        exclude(group = "org.slf4j", module = "slf4j-api")
    }
    testImplementation(libs.aether.database)
    testImplementation(libs.aether.hook)
    testImplementation(libs.aether.config.yaml)
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.mockito.core)
}

extra["aetherAddonArchiveName"] = "AS-bank"
extra["aetherAddonIncludeRuntime"] = false

val addonPackagingScript = rootProject.projectDir.parentFile.resolve("AetherLib/gradle/aether-addon-packaging.gradle")
    .takeIf { it.exists() }
    ?: file("${System.getProperty("user.home")}/.m2/repository/com/aether/aether-bom/1.0.0-SNAPSHOT/aether-addon-packaging.gradle")
apply(from = addonPackagingScript)
