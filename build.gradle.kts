import java.security.MessageDigest
import java.util.HexFormat

plugins {
    id("java")
}

allprojects {
    group = "com.aether.sky"
    version = rootProject.property("version").toString()
}

subprojects {
    apply(plugin = "java-library")

    java {
        toolchain {
            languageVersion.set(JavaLanguageVersion.of(25))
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
        "testRuntimeOnly"(rootProject.libs.caffeine)
    }

    tasks.withType<JavaCompile>().configureEach {
        options.encoding = "UTF-8"
        options.release.set(25)
        options.compilerArgs.addAll(listOf("-parameters", "-Xlint:unchecked", "-Xlint:deprecation"))
    }

    tasks.withType<Test>().configureEach {
        useJUnitPlatform()
        val sqliteTmp = layout.buildDirectory.dir("tmp/sqlite").get().asFile
        doFirst { sqliteTmp.mkdirs() }
        systemProperty("org.sqlite.tmpdir", sqliteTmp.absolutePath)
    }
}

val officialAddons = project(":addons").childProjects.values
officialAddons.forEach { evaluationDependsOn(it.path) }
evaluationDependsOn(":plugin")

val coreArchive = project(":plugin").tasks.named<Jar>("jar").flatMap { it.archiveFile }
val addonArchives = officialAddons.map { addon ->
    addon.tasks.named<Jar>("jar").flatMap { it.archiveFile }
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
