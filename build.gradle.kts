import java.security.MessageDigest
import java.util.HexFormat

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
    ":addons:bank",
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

(fullAddons + ":plugin").forEach { evaluationDependsOn(it) }

val coreArchive = project(":plugin").tasks.named<Jar>("shadowJar").flatMap { it.archiveFile }
val addonArchives = fullAddons.map { path ->
    project(path).tasks.named<Jar>("shadowJar").flatMap { it.archiveFile }
}
val manifestFile = layout.buildDirectory.file("generated/bundle/bundle-manifest.json")
val bundleCoreVersion = version.toString()
val bundleManifest = tasks.register("bundleManifest") {
    inputs.file(coreArchive)
    inputs.files(addonArchives)
    inputs.property("coreVersion", bundleCoreVersion)
    outputs.file(manifestFile)
    doLast {
        val jars = listOf("AetherSky.jar" to coreArchive.get().asFile) + addonArchives.map {
            val jar = it.get().asFile
            "addons/${jar.name}" to jar
        }
        val hashes = jars.joinToString(",\n") { (path, file) ->
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().buffered().use { input ->
                val buffer = ByteArray(8192)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    digest.update(buffer, 0, read)
                }
            }
            """    {"path": "$path", "sha256": "${HexFormat.of().formatHex(digest.digest())}"}"""
        }
        manifestFile.get().asFile.apply {
            parentFile.mkdirs()
            writeText("""{
  "coreVersion": "$bundleCoreVersion",
  "spiVersion": 2,
  "files": [
$hashes
  ]
}
""")
        }
    }
}

tasks.register<Zip>("bundle") {
    group = "distribution"
    archiveFileName.set("AetherSky-v2-Bundle.zip")
    destinationDirectory.set(layout.buildDirectory.dir("distributions"))
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
    from(coreArchive) { rename { "AetherSky.jar" } }
    from(addonArchives) { into("addons") }
    from(bundleManifest)
}
