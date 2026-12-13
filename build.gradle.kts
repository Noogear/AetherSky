import java.security.MessageDigest
import java.util.HexFormat

plugins {
    id("java")
    id("com.aether.java25") apply false
    id("com.aether.library") apply false
    id("com.aether.plugin") apply false
    id("com.aether.addon") apply false
    id("com.aether.purity")
}

allprojects {
    group = "com.aether.sky"
    version = rootProject.property("version").toString()
}

subprojects {
    repositories {
        mavenLocal()
        mavenCentral()
        maven("https://repo.papermc.io/repository/maven-public/")
        maven("https://maven.enginehub.org/repo/")
        maven("https://repo.momirealms.net/snapshots")
        maven("https://repo.bluecolored.de/releases")
        exclusiveContent {
            forRepository { maven("https://repo.codemc.io/repository/maven-releases/") }
            filter { includeGroup("com.github.retrooper") }
        }
        exclusiveContent {
            forRepository { maven("https://repo.extendedclip.com/releases/") }
            filter { includeGroup("me.clip") }
        }
    }
}

aetherPurity {
    forbiddenApiImportPrefixes.set(listOf("com.aether.sky.core.", "com.aether.sky.dist.", "com.aether.sky.hook."))
    forbiddenContentImportPrefixes.set(listOf("com.aether.sky.core.", "com.aether.sky.dist."))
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
