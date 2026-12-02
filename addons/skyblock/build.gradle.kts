import com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar

plugins {
    id("com.gradleup.shadow")
}

dependencies {
    compileOnly(project(":api"))
    compileOnly(libs.aether.command)
    compileOnly(libs.aether.item)
    compileOnly(libs.aether.gui)
    compileOnly(libs.paper.api)

    testImplementation(project(":api"))
    testImplementation(project(":plugin"))
    testImplementation(libs.aether.command)
    testImplementation(libs.aether.item)
    testImplementation(libs.aether.gui)
    testImplementation(libs.aether.config.yaml)
    testImplementation(libs.paper.api)
}

tasks.named<Jar>("jar") {
    archiveBaseName.set("AS-skyblock")
    archiveClassifier.set("plain")
}

tasks.named<ShadowJar>("shadowJar") {
    archiveBaseName.set("AS-skyblock")
    archiveClassifier.set("")
    configurations = emptyList()
    relocate("com.aether.command", "com.aether.sky.libs.aether.command")
    relocate("com.aether.item", "com.aether.sky.libs.aether.item")
    relocate("com.aether.gui", "com.aether.sky.libs.aether.gui")
    relocate("net.momirealms.sparrow.ui", "com.aether.sky.libs.sparrow.ui")
}

tasks.named("assemble") {
    dependsOn(tasks.named("shadowJar"))
}
