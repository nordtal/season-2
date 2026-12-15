package eu.nordtal.season.build

import groovy.json.JsonSlurper
import org.gradle.api.GradleException
import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Duration
import java.util.HexFormat
import java.util.Properties
import java.util.zip.ZipFile

/**
 * The Minecraft instance that [MinecraftInstanceChooser] saved in its store file: whether Fabric runs there, its bridge mod
 * of `:bridge-mod`, its compatible Fabric API jar, and the port and token read from `config/nordtal-bridge.properties`.
 */
object MinecraftInstance {
    /** The port that a new settings file of the bridge mod names. */
    const val BRIDGE_PORT = 29415

    private const val BRIDGE_PREFIX = "nordtal-bridge-"
    private const val FABRIC_API_MOD_ID = "fabric-api"
    private const val FABRIC_MAVEN_BASE = "https://maven.fabricmc.net"
    private const val VERSIONS_TOML = "gradle/libs.versions.toml"
    private const val SETTINGS = "config/nordtal-bridge.properties"
    private val SHA256_PATTERN = Regex("[0-9a-f]{64}")

    private data class FabricApiJar(
        val file: File,
        val version: String,
    )

    private data class ParsedVersion(
        val numbers: List<Int>,
        val minecraft: String?,
    )

    /** Returns the chosen instance, or throws when none is chosen or its folder is gone. */
    fun chosen(store: File): File {
        val saved =
            saved(store)
                ?: throw GradleException("No Minecraft instance is chosen yet. Run 'pack: 1. choose Minecraft instance' first.")
        return folder(saved) ?: throw GradleException("$saved does not exist any more. Run 'pack: 1. choose Minecraft instance' again.")
    }

    private fun saved(store: File): String? =
        store.takeIf { it.isFile }?.let { file -> Properties().apply { file.reader().use { load(it) } }.getProperty("instance") }

    /** The folder [saved] names, or null when it is gone. */
    private fun folder(saved: String): File? = File(saved).absoluteFile.takeIf { it.isDirectory }

    /**
     * Whether Fabric Loader runs in [instance]: its `.fabric` folder, which the loader writes on the first start, a Prism or
     * MultiMC `mmc-pack.json` beside the game folder that names the loader, or a Fabric version of the vanilla launcher.
     */
    fun fabric(instance: File): Boolean =
        instance.resolve(".fabric").isDirectory ||
            instance.parentFile
                ?.resolve(
                    "mmc-pack.json",
                )?.takeIf { it.isFile }
                ?.readText()
                ?.contains("net.fabricmc.fabric-loader") == true ||
            instance
                .resolve("versions")
                .listFiles()
                .orEmpty()
                .any { it.isDirectory && it.name.startsWith("fabric-loader-") }

    /**
     * The folder that Fabric reads mods from in [instance]. Every launcher loads the jars in `mods/`. The NoRisk launcher
     * points Fabric at a folder of its own per version and adds the loose jars of `mods/` to it.
     */
    fun mods(instance: File): File = instance.resolve("mods")

    /** Reads the pinned `fabric-api` version from `gradle/libs.versions.toml` inside [repository]. */
    fun pinnedFabricApiVersion(repository: File): String {
        val toml = repository.resolve(VERSIONS_TOML)
        if (!toml.isFile) {
            throw GradleException("$toml does not exist. Cannot determine the required fabric-api version.")
        }
        var inVersions = false
        for (rawLine in toml.readLines()) {
            val line = rawLine.substringBefore('#').trim()
            if (line.isEmpty()) continue
            if (line.startsWith('[') && line.endsWith(']')) {
                inVersions = line == "[versions]"
                continue
            }
            if (!inVersions) continue
            val match = Regex("""^fabric-api\s*=\s*"([^"]+)"$""").matchEntire(line)
            if (match != null) {
                return match.groupValues[1].trim()
            }
        }
        throw GradleException("$toml does not pin fabric-api under [versions].")
    }

    /**
     * Returns whether [installedVersion] satisfies [pinnedVersion]: same Minecraft build metadata when pinned
     * (e.g. `+26.3`) and semantic version greater than or equal to the pinned version.
     */
    fun isCompatibleFabricApi(
        installedVersion: String,
        pinnedVersion: String,
    ): Boolean {
        val installed = parseVersion(installedVersion) ?: return false
        val pinned = parseVersion(pinnedVersion) ?: return false
        if (pinned.minecraft != null && installed.minecraft != pinned.minecraft) {
            return false
        }
        val length = maxOf(installed.numbers.size, pinned.numbers.size)
        for (i in 0 until length) {
            val a = installed.numbers.getOrElse(i) { 0 }
            val b = pinned.numbers.getOrElse(i) { 0 }
            if (a != b) return a > b
        }
        return true
    }

    private fun parseVersion(raw: String): ParsedVersion? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        val plus = trimmed.indexOf('+')
        val core = if (plus >= 0) trimmed.substring(0, plus) else trimmed
        val minecraft = if (plus >= 0) trimmed.substring(plus + 1).ifEmpty { null } else null
        val numbers =
            core.split('.').map { part ->
                part.toIntOrNull() ?: return null
            }
        if (numbers.isEmpty()) return null
        return ParsedVersion(numbers, minecraft)
    }

    private fun fabricApiJars(modsDir: File): List<FabricApiJar> =
        modsDir
            .listFiles()
            .orEmpty()
            .filter { it.isFile && it.name.endsWith(".jar") }
            .mapNotNull { jar ->
                val version = readFabricApiVersion(jar) ?: return@mapNotNull null
                FabricApiJar(jar, version)
            }.sortedBy { it.file.name }

    private fun readFabricApiVersion(jar: File): String? =
        try {
            ZipFile(jar).use { zip ->
                val entry = zip.getEntry("fabric.mod.json") ?: return null
                val text = zip.getInputStream(entry).bufferedReader().use { it.readText() }
                val json = JsonSlurper().parseText(text) as? Map<*, *> ?: return null
                if (json["id"] != FABRIC_API_MOD_ID) return null
                (json["version"] as? String)?.trim()?.ifEmpty { null }
            }
        } catch (_: Exception) {
            null
        }

    /**
     * Downloads the bridge mod of the newest release with [gh] in [repository] into the chosen instance, ensures a
     * compatible Fabric API jar (>= the version pinned in `gradle/libs.versions.toml`) is present in `mods/` by
     * downloading and SHA-256 verifying it when missing, removes older bridge jars and writes the settings file once.
     */
    fun installBridge(
        store: File,
        gh: String,
        repository: File,
        fabricMavenBaseUrl: String = FABRIC_MAVEN_BASE,
    ): File {
        val instance = chosen(store)
        if (!fabric(instance)) {
            throw GradleException(
                "$instance has no Fabric. Start the instance once with Fabric Loader, or copy the commands of each preview.",
            )
        }
        val pinnedFabricApi = pinnedFabricApiVersion(repository)
        val download = Files.createTempDirectory("bridge").toFile()
        try {
            run(gh, repository, listOf("release", "download", "--pattern", "$BRIDGE_PREFIX*.jar", "--dir", download.absolutePath))
            val jar =
                download.listFiles().orEmpty().singleOrNull { bridge(it) }
                    ?: throw GradleException("The newest release has no single $BRIDGE_PREFIX<version>.jar.")
            val mods = mods(instance).apply { mkdirs() }
            val existingFabricApis = fabricApiJars(mods)
            val compatibleFabricApi = existingFabricApis.firstOrNull { isCompatibleFabricApi(it.version, pinnedFabricApi) }
            val downloadedFabricApi =
                if (compatibleFabricApi == null) {
                    downloadFabricApi(pinnedFabricApi, download, fabricMavenBaseUrl)
                } else {
                    null
                }
            val toDelete =
                buildList {
                    addAll(mods.listFiles().orEmpty().filter { bridge(it) && it.name != jar.name })
                    if (downloadedFabricApi != null) {
                        addAll(existingFabricApis.map { it.file }.filter { it.name != downloadedFabricApi.name })
                    }
                }
            toDelete.forEach {
                if (!it.delete()) {
                    throw GradleException(
                        "$it cannot be deleted. Close Minecraft and install the bridge mod again.",
                    )
                }
            }
            val target = jar.copyTo(mods.resolve(jar.name), overwrite = true)
            if (downloadedFabricApi != null) {
                downloadedFabricApi.copyTo(mods.resolve(downloadedFabricApi.name), overwrite = true)
            }
            settings(instance) ?: writeSettings(instance)
            return target
        } finally {
            download.deleteRecursively()
        }
    }

    private fun downloadFabricApi(
        version: String,
        targetDir: File,
        mavenBaseUrl: String,
    ): File {
        val base = mavenBaseUrl.trimEnd('/')
        val jarName = "fabric-api-$version.jar"
        val jarUrl = "$base/net/fabricmc/fabric-api/fabric-api/$version/$jarName"
        val shaUrl = "$jarUrl.sha256"
        val client =
            HttpClient
                .newBuilder()
                .connectTimeout(Duration.ofSeconds(15))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build()
        val expectedSha = fetchExpectedSha256(client, version, shaUrl)
        val jarBytes = fetchJarBytes(client, version, jarUrl)
        val actualSha = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(jarBytes))
        if (actualSha != expectedSha) {
            throw GradleException(
                "fabric-api $version failed SHA-256 verification. Expected $expectedSha, got $actualSha.",
            )
        }
        val target = targetDir.resolve(jarName)
        target.writeBytes(jarBytes)
        return target
    }

    private fun fetchExpectedSha256(
        client: HttpClient,
        version: String,
        shaUrl: String,
    ): String {
        val response =
            try {
                client.send(
                    HttpRequest
                        .newBuilder(URI.create(shaUrl))
                        .timeout(Duration.ofSeconds(20))
                        .GET()
                        .build(),
                    HttpResponse.BodyHandlers.ofString(),
                )
            } catch (failure: Exception) {
                throw GradleException(
                    "Could not reach Fabric Maven to download fabric-api $version (${failure.message ?: failure.javaClass.simpleName}). " +
                        "Check your connection or install fabric-api $version manually.",
                    failure,
                )
            }
        if (response.statusCode() != 200) {
            throw GradleException(
                "Could not download fabric-api $version checksum (HTTP ${response.statusCode()}). " +
                    "Install fabric-api $version manually or try again later.",
            )
        }
        val sha =
            response
                .body()
                .trim()
                .split(Regex("\\s+"))
                .firstOrNull()
                ?.lowercase()
                .orEmpty()
        if (!SHA256_PATTERN.matches(sha)) {
            throw GradleException("Fabric Maven returned an invalid SHA-256 checksum for fabric-api $version.")
        }
        return sha
    }

    private fun fetchJarBytes(
        client: HttpClient,
        version: String,
        jarUrl: String,
    ): ByteArray {
        val response =
            try {
                client.send(
                    HttpRequest
                        .newBuilder(URI.create(jarUrl))
                        .timeout(Duration.ofSeconds(60))
                        .GET()
                        .build(),
                    HttpResponse.BodyHandlers.ofByteArray(),
                )
            } catch (failure: Exception) {
                throw GradleException(
                    "Could not reach Fabric Maven to download fabric-api $version (${failure.message ?: failure.javaClass.simpleName}). " +
                        "Check your connection or install fabric-api $version manually.",
                    failure,
                )
            }
        if (response.statusCode() != 200) {
            throw GradleException(
                "Could not download fabric-api $version (HTTP ${response.statusCode()}). " +
                    "Install fabric-api $version manually or try again later.",
            )
        }
        return response.body()
    }

    private fun bridge(file: File) = file.isFile && file.name.startsWith(BRIDGE_PREFIX) && file.name.endsWith(".jar")

    /** The port and token of the settings file in [instance], or null while it is missing or names no valid pair. */
    private fun settings(instance: File): Pair<Int, String>? {
        val file = instance.resolve(SETTINGS).takeIf { it.isFile } ?: return null
        val properties = Properties().apply { file.reader().use { load(it) } }
        val port =
            properties
                .getProperty("port")
                ?.trim()
                ?.toIntOrNull()
                ?.takeIf { it in 1024..65535 }
        val token = properties.getProperty("token")?.trim()?.takeIf { it.length >= 16 }
        return if (port != null && token != null) port to token else null
    }

    private fun writeSettings(instance: File) {
        val token = HexFormat.of().formatHex(ByteArray(16).also { SecureRandom().nextBytes(it) })
        instance.resolve(SETTINGS).apply { parentFile.mkdirs() }.writeText("port=$BRIDGE_PORT\ntoken=$token\n")
    }

    /**
     * The chosen instance as `instance`, `fabric`, `bridge` (the name of the one installed jar), `fabricApi` (the
     * compatible Fabric API jar name when [repository] pins one), `fabricApiRequired` (the pinned version), `problem`
     * (a sentence while `mods` holds several bridge jars or lacks Fabric API), `port` and `token`, or only `instance`
     * as null while none is chosen or its folder is gone.
     */
    fun describe(
        store: File,
        repository: File? = null,
    ): Map<String, Any?> {
        val instance = saved(store)?.let(::folder) ?: return mapOf("instance" to null)
        val settings = settings(instance)
        val modsDir = mods(instance)
        val bridges =
            modsDir
                .listFiles()
                .orEmpty()
                .filter { bridge(it) }
                .map { it.name }
                .sorted()
        val pinnedFabricApi =
            repository
                ?.takeIf { it.resolve(VERSIONS_TOML).isFile }
                ?.let { pinnedFabricApiVersion(it) }
        val installedFabricApi =
            pinnedFabricApi?.let { pinned ->
                fabricApiJars(modsDir).firstOrNull { isCompatibleFabricApi(it.version, pinned) }?.file?.name
            }
        val bridgeProblem =
            bridges.takeIf { it.size > 1 }?.let {
                "mods holds more than one bridge mod: ${it.joinToString(", ")}. Close Minecraft and install the bridge mod again."
            }
        val fabricApiProblem =
            if (bridgeProblem == null && bridges.size == 1 && pinnedFabricApi != null && installedFabricApi == null) {
                "fabric-api $pinnedFabricApi is missing. Click Update Bridge Mod to install it."
            } else {
                null
            }
        return linkedMapOf<String, Any?>(
            "instance" to instance.absolutePath,
            "fabric" to fabric(instance),
            "bridge" to bridges.singleOrNull(),
            "problem" to (bridgeProblem ?: fabricApiProblem),
            "port" to settings?.first,
            "token" to settings?.second,
        ).apply {
            if (pinnedFabricApi != null) {
                put("fabricApi", installedFabricApi)
                put("fabricApiRequired", pinnedFabricApi)
            }
        }
    }
}
