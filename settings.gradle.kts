pluginManagement {
    val lib = listOf(file(".ci-aetherlib"), file("../.ci-aetherlib"), file("../AetherLib"))
        .first { it.resolve("build-logic/settings.gradle.kts").isFile }
    includeBuild(lib.resolve("build-logic"))
    settings.extra["aetherLibDir"] = lib
}

rootProject.name = "AetherSky"

include(
    ":api",
    ":plugin",
    ":addons:skyblock",
    ":addons:ui",
    ":addons:blueprints",
    ":addons:bank",
    ":addons:visuals",
    ":addons:chat",
    ":addons:maps",
    ":addons:perks",
    ":addons:warps",
    ":addons:biomes",
    ":addons:advancements"
)

val aetherLibDir = extra["aetherLibDir"] as File
includeBuild(aetherLibDir)
if (file("../AetherQuests/settings.gradle.kts").isFile) {
    includeBuild("../AetherQuests")
}

dependencyResolutionManagement {
    versionCatalogs {
        create("libs") { from(files(aetherLibDir.resolve("gradle/libs.versions.toml"))) }
    }
}
