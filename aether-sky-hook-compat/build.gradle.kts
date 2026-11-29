dependencies {
    compileOnly(project(":aether-sky-api"))
    api(libs.aether.hook)
    compileOnly(libs.paper.api)
    compileOnly(libs.placeholderapi)
    compileOnly(libs.vault.api) {
        isTransitive = false
    }
    compileOnly(libs.worldguard.bukkit) {
        isTransitive = false
    }
    compileOnly("com.sk89q.worldguard:worldguard-core:7.0.12") {
        isTransitive = false
    }
    compileOnly(libs.fawe.core)
    compileOnly(libs.fawe.bukkit)
    compileOnly(libs.bluemap.api)
}
