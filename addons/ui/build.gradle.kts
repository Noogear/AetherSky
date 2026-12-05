plugins {
    `java-library`
    id("com.gradleup.shadow")
}

dependencies {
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
    implementation(libs.sparrow.ui) {
        exclude(group = "net.kyori")
        exclude(group = "org.jetbrains")
    }

    testImplementation(project(":api"))
    testImplementation(libs.paper.api)
    testImplementation(libs.aether.config.yaml)
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.mockito.core)
}

extra["aetherAddonArchiveName"] = "AS-ui"
extra["aetherAddonIncludeRuntime"] = true
extra["aetherAddonRelocatePrefix"] = "com.aether.sky.addon.ui.libs"
extra["aetherAddonRelocateMap"] = mapOf(
    "com.aether.gui" to "gui",
    "com.aether.item" to "item",
    "com.aether.common" to "common",
    "com.aether.runtime" to "runtime",
    "com.aether.loop" to "loop",
    "com.aether.hook" to "hook",
    "net.momirealms.sparrow.ui" to "sparrow"
)

val addonPackagingScript = rootProject.projectDir.parentFile.resolve("AetherLib/gradle/aether-addon-packaging.gradle")
    .takeIf { it.exists() }
    ?: file("${System.getProperty("user.home")}/.m2/repository/com/aether/aether-bom/1.0.0-SNAPSHOT/aether-addon-packaging.gradle")
apply(from = addonPackagingScript)
