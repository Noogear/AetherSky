plugins {
    id("java")
    id("com.gradleup.shadow") version "9.4.1" apply false
}

allprojects {
    group = "com.aether.sky"
    version = "1.0.0-SNAPSHOT"
}

subprojects {
    apply(plugin = "java-library")

    java {
        toolchain {
            languageVersion.set(JavaLanguageVersion.of(21))
        }
        withSourcesJar()
    }

    repositories {
        mavenLocal()
        mavenCentral()
        maven("https://repo.papermc.io/repository/maven-public/")
        maven("https://maven.enginehub.org/repo/")
        maven("https://repo.momirealms.net/snapshots")
        maven("https://repo.bluecolored.de/releases")
        exclusiveContent {
            forRepository {
                maven("https://repo.codemc.io/repository/maven-releases/")
            }
            filter {
                includeGroup("com.github.retrooper")
            }
        }
        exclusiveContent {
            forRepository {
                maven("https://repo.extendedclip.com/releases/")
            }
            filter {
                includeGroup("me.clip")
            }
        }
    }

    dependencies {
        "compileOnly"(rootProject.libs.jetbrains.annotations)
        "testImplementation"(rootProject.libs.jetbrains.annotations)
        "testImplementation"(rootProject.libs.junit.jupiter)
        "testImplementation"(rootProject.libs.mockito.core)
        "testRuntimeOnly"("org.junit.platform:junit-platform-launcher")
    }

    tasks.withType<JavaCompile>().configureEach {
        options.encoding = "UTF-8"
        options.release.set(21)
        options.compilerArgs.addAll(listOf("-parameters", "-Xlint:unchecked", "-Xlint:deprecation"))
    }

    tasks.withType<Test>().configureEach {
        useJUnitPlatform()
        val sqliteTmp = layout.buildDirectory.dir("tmp/sqlite").get().asFile
        doFirst { sqliteTmp.mkdirs() }
        systemProperty("org.sqlite.tmpdir", sqliteTmp.absolutePath)
    }
}

fun registerDistributionBundle(taskName: String, classifier: String, addonProjects: List<String>) =
    tasks.register<Zip>(taskName) {
        group = "distribution"
        description = "Packages AetherSky Core + selected official addons into a ready-to-drop plugins/ bundle ($classifier)."
        archiveBaseName.set("AetherSky")
        archiveClassifier.set(classifier)
        destinationDirectory.set(layout.buildDirectory.dir("distributions"))

        val coreShadow = project(":plugin").tasks.named("shadowJar")
        dependsOn(coreShadow)
        from(coreShadow)

        addonProjects.forEach { path ->
            val addonShadow = project(path).tasks.named("shadowJar")
            dependsOn(addonShadow)
            from(addonShadow) {
                into("AetherSky/addons")
            }
        }
    }

val minimalAddons = listOf(":addons:skyblock")
val standardAddons = minimalAddons + listOf(
    ":addons:ui",
    ":addons:blueprints",
    ":addons:economy",
    ":addons:warps",
    ":addons:limits",
    ":addons:perks",
    ":addons:biomes"
)
val fullAddons = standardAddons + listOf(
    ":addons:visuals",
    ":addons:chat",
    ":addons:maps"
)

val distMinimalBundle = registerDistributionBundle("distMinimalBundle", "minimal-bundle", minimalAddons)
val distStandardBundle = registerDistributionBundle("distStandardBundle", "standard-bundle", standardAddons)
val distFullBundle = registerDistributionBundle("distFullBundle", "full-bundle", fullAddons)

tasks.register("distBundles") {
    group = "distribution"
    description = "Builds minimal, standard, and full AetherSky distribution bundles."
    dependsOn(distMinimalBundle, distStandardBundle, distFullBundle)
}
