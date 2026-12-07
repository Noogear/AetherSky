plugins {
    `java-library`
}

dependencies {
    compileOnly(libs.aether.runtime)
    testImplementation(libs.aether.runtime)
    compileOnly(project(":api"))
    compileOnly(libs.paper.api)

    implementation(libs.aether.gui) {
        exclude(group = "com.aether", module = "aether-config-core")
        exclude(group = "com.aether", module = "aether-config-paper")
        exclude(group = "com.aether", module = "aether-text")
        exclude(group = "com.aether", module = "aether-prompt")
        exclude(group = "com.aether", module = "aether-action")
        exclude(group = "com.aether", module = "aether-economy")
        exclude(group = "net.kyori")
        exclude(group = "org.yaml")
        exclude(group = "org.jetbrains")
    }
    implementation(libs.aether.item) {
        exclude(group = "com.aether", module = "aether-config-core")
        exclude(group = "com.aether", module = "aether-text")
        exclude(group = "net.kyori")
        exclude(group = "org.yaml")
        exclude(group = "org.jetbrains")
    }
    compileOnly(libs.sparrow.ui) {
        exclude(group = "net.kyori")
        exclude(group = "org.jetbrains")
    }

    testImplementation(project(":api"))
    testImplementation(libs.paper.api)
    testImplementation(libs.sparrow.ui) {
        exclude(group = "net.kyori")
        exclude(group = "org.jetbrains")
    }
    testImplementation(libs.aether.config.yaml)
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.mockito.core)
}

extra["aetherAddonArchiveName"] = "AS-ui"

val aetherLibVersion = libs.versions.aetherLib.get()
val addonPackagingScript = listOf(
    rootProject.file(".ci-aetherlib/gradle/aether-addon-packaging.gradle"),
    rootProject.projectDir.resolve("../.ci-aetherlib/gradle/aether-addon-packaging.gradle"),
    rootProject.projectDir.resolve("../AetherLib/gradle/aether-addon-packaging.gradle"),
    file(System.getProperty("user.home")).resolve(".m2/repository/com/aether/aether-bom/$aetherLibVersion/aether-addon-packaging.gradle")
).first { it.isFile }
apply(from = addonPackagingScript)
