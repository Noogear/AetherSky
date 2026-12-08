dependencies {
    annotationProcessor("com.aether:aether-database-apt:${libs.versions.aetherLib.get()}")
    compileOnly(project(":api"))
    testImplementation(project(":api"))
    implementation(libs.aether.config.yaml)
    implementation(libs.aether.hook)
    implementation(libs.aether.item)
    implementation(libs.aether.common)
    implementation(libs.aether.loop)
    implementation(libs.aether.runtime)
    implementation(libs.aether.world)
    implementation(libs.aether.packet)
    implementation(libs.aether.database)
    compileOnly(libs.hikaricp) {
        exclude(group = "org.slf4j", module = "slf4j-api")
    }
    implementation(libs.aether.protection) {
        isTransitive = false
    }

    compileOnly(libs.fastutil)
    compileOnly(libs.jedis)
    testImplementation(libs.jedis)
    compileOnly(libs.paper.api)

    testImplementation(libs.fastutil)
    testImplementation(libs.paper.api)
    testImplementation(libs.hikaricp)
    testImplementation(libs.sqlite.jdbc)
    listOf("bank", "biomes", "blueprints", "chat", "perks", "ui", "visuals", "warps").forEach {
        testImplementation(project(":addons:$it"))
    }
}

tasks.named<Test>("test") {
    inputs.files(rootProject.fileTree("addons") {
        include("*/src/main/java/**/*.java", "*/src/main/resources/lang/*.yml")
    }).withPathSensitivity(PathSensitivity.RELATIVE)
}


extra["aetherPluginName"] = "AetherSky"
extra["aetherPluginProjects"] = listOf(":api")

val aetherLibVersion = libs.versions.aetherLib.get()
val convention = listOf(
    rootProject.file(".ci-aetherlib/gradle/aether-plugin-convention.gradle"),
    rootProject.projectDir.resolve("../.ci-aetherlib/gradle/aether-plugin-convention.gradle"),
    rootProject.projectDir.resolve("../AetherLib/gradle/aether-plugin-convention.gradle"),
    file(System.getProperty("user.home")).resolve(".m2/repository/com/aether/aether-bom/$aetherLibVersion/aether-plugin-convention.gradle")
).first { it.isFile }
apply(from = convention)
