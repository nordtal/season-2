package eu.nordtal.season.build

import com.sun.net.httpserver.HttpServer
import org.gradle.api.GradleException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.util.HexFormat
import java.util.Properties
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class MinecraftInstanceTest {
    @TempDir
    lateinit var root: File

    private val store by lazy { root.resolve("minecraft-instance.properties") }
    private val ghLog by lazy { root.resolve("gh.log") }

    private fun writeCatalog(fabricApiVersion: String = "0.169.0+26.3") {
        root.resolve("gradle/libs.versions.toml").apply {
            parentFile.mkdirs()
            writeText(
                """
                [versions]
                fabric-api = "$fabricApiVersion"
                """.trimIndent(),
            )
        }
    }

    private fun fabricModJarBytes(
        id: String,
        version: String,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("fabric.mod.json"))
            zip.write("""{"schemaVersion":1,"id":"$id","version":"$version"}""".toByteArray())
            zip.closeEntry()
        }
        return out.toByteArray()
    }

    private fun writeFabricApiJar(
        modsDir: File,
        fileName: String,
        version: String,
    ): File =
        modsDir.resolve(fileName).apply {
            parentFile.mkdirs()
            writeBytes(fabricModJarBytes("fabric-api", version))
        }

    private fun sha256(bytes: ByteArray): String = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))

    private fun withFabricMaven(
        version: String,
        jarBytes: ByteArray = fabricModJarBytes("fabric-api", version),
        shaOverride: String? = null,
        block: (baseUrl: String) -> Unit,
    ) {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val jarPath = "/net/fabricmc/fabric-api/fabric-api/$version/fabric-api-$version.jar"
        val shaBody = (shaOverride ?: sha256(jarBytes)).toByteArray()
        server.createContext(jarPath) { exchange ->
            exchange.sendResponseHeaders(200, jarBytes.size.toLong())
            exchange.responseBody.use { it.write(jarBytes) }
        }
        server.createContext("$jarPath.sha256") { exchange ->
            exchange.sendResponseHeaders(200, shaBody.size.toLong())
            exchange.responseBody.use { it.write(shaBody) }
        }
        server.start()
        try {
            block("http://127.0.0.1:${server.address.port}")
        } finally {
            server.stop(0)
        }
    }

    /** An instance folder under [root] that the chooser saved, as a launcher of any kind lays it out. */
    private fun chosen(name: String = "instance"): File {
        val instance = root.resolve(name).apply { resolve("resourcepacks").mkdirs() }
        Properties().apply { setProperty("instance", instance.absolutePath) }.also { properties ->
            store.writer().use { properties.store(it, null) }
        }
        return instance
    }

    /** A stub of gh that logs its calls and downloads the asset [asset] into the folder after `--dir`. */
    private fun gh(asset: String = "nordtal-bridge-0.63.0.jar"): String {
        val gh = root.resolve("gh")
        gh.writeText(
            """
            #!/bin/sh
            echo "${'$'}*" >> '${ghLog.absolutePath}'
            while [ "${'$'}#" -gt 0 ]; do
              if [ "${'$'}1" = "--dir" ]; then printf 'jar' > "${'$'}2/$asset"; fi
              shift
            done
            """.trimIndent(),
        )
        gh.setExecutable(true)
        return gh.absolutePath
    }

    private fun settings(instance: File) =
        Properties().apply { instance.resolve("config/nordtal-bridge.properties").reader().use { load(it) } }

    @Test
    fun anInstanceWithoutAChoiceIsRefusedWithWhatToDo() {
        val failure = assertThrows<GradleException> { MinecraftInstance.chosen(store) }
        assertTrue(failure.message!!.startsWith("No Minecraft instance is chosen yet."), failure.message)
    }

    @Test
    fun theFolderTheChooserSavedIsTheInstance() {
        val instance = chosen()
        assertEquals(instance.absoluteFile, MinecraftInstance.chosen(store))
    }

    @Test
    fun fabricShowsInItsOwnFolderOrInTheLauncherFilesBesideTheInstance() {
        val bare = chosen("bare")
        assertFalse(MinecraftInstance.fabric(bare))

        val started = root.resolve("started").apply { resolve(".fabric").mkdirs() }
        assertTrue(MinecraftInstance.fabric(started))

        val prism = root.resolve("prism").apply { resolve("minecraft").mkdirs() }
        prism.resolve("mmc-pack.json").writeText("""{ "components": [ { "uid": "net.fabricmc.fabric-loader" } ] }""")
        assertTrue(MinecraftInstance.fabric(prism.resolve("minecraft")))

        val vanilla = root.resolve("vanilla").apply { resolve("versions/fabric-loader-0.20.1-26.2").mkdirs() }
        assertTrue(MinecraftInstance.fabric(vanilla))

        val forge = root.resolve("forge").apply { resolve("versions/26.2-forge-60.0.0").mkdirs() }
        assertFalse(MinecraftInstance.fabric(forge))
    }

    @Test
    fun fabricApiCompatibilityChecksMinecraftSuffixAndMinimumSemver() {
        assertTrue(MinecraftInstance.isCompatibleFabricApi("0.169.0+26.3", "0.169.0+26.3"))
        assertTrue(MinecraftInstance.isCompatibleFabricApi("0.170.0+26.3", "0.169.0+26.3"))
        assertTrue(MinecraftInstance.isCompatibleFabricApi("0.169.1+26.3", "0.169.0+26.3"))
        assertFalse(MinecraftInstance.isCompatibleFabricApi("0.168.9+26.3", "0.169.0+26.3"))
        assertFalse(MinecraftInstance.isCompatibleFabricApi("0.169.0+26.2", "0.169.0+26.3"))
        assertFalse(MinecraftInstance.isCompatibleFabricApi("0.169.0", "0.169.0+26.3"))
    }

    @Test
    fun theBridgeModReplacesAnOlderOneAndDownloadsVerifiedFabricApiWhenMissing() {
        writeCatalog("0.169.0+26.3")
        val instance = chosen().apply { resolve(".fabric").mkdirs() }
        val mods = instance.resolve("mods").apply { mkdirs() }
        mods.resolve("nordtal-bridge-0.62.0.jar").writeText("old")
        mods.resolve("sodium.jar").writeText("other")

        withFabricMaven("0.169.0+26.3") { baseUrl ->
            val jar = MinecraftInstance.installBridge(store, gh(), root, baseUrl)

            assertEquals(mods.resolve("nordtal-bridge-0.63.0.jar"), jar)
            assertEquals(
                listOf("fabric-api-0.169.0+26.3.jar", "nordtal-bridge-0.63.0.jar", "sodium.jar"),
                mods.list()!!.sorted(),
            )
            assertTrue(ghLog.readText().startsWith("release download --pattern nordtal-bridge-*.jar --dir "), ghLog.readText())
            val settings = settings(instance)
            assertEquals("29415", settings.getProperty("port"))
            assertTrue(settings.getProperty("token").matches(Regex("[0-9a-f]{32}")), settings.getProperty("token"))
        }
    }

    @Test
    fun aCompatibleExistingFabricApiJarSkipsDownloadAndKeepsTheInstalledJar() {
        writeCatalog("0.169.0+26.3")
        val instance = chosen().apply { resolve(".fabric").mkdirs() }
        val mods = instance.resolve("mods").apply { mkdirs() }
        writeFabricApiJar(mods, "custom-fabric-api.jar", "0.171.0+26.3")

        val jar = MinecraftInstance.installBridge(store, gh(), root, "http://127.0.0.1:1")

        assertEquals(mods.resolve("nordtal-bridge-0.63.0.jar"), jar)
        assertEquals(listOf("custom-fabric-api.jar", "nordtal-bridge-0.63.0.jar"), mods.list()!!.sorted())
    }

    @Test
    fun anOlderFabricApiJarIsReplacedWithThePinnedVersion() {
        writeCatalog("0.169.0+26.3")
        val instance = chosen().apply { resolve(".fabric").mkdirs() }
        val mods = instance.resolve("mods").apply { mkdirs() }
        writeFabricApiJar(mods, "fabric-api-0.165.0+26.3.jar", "0.165.0+26.3")

        withFabricMaven("0.169.0+26.3") { baseUrl ->
            MinecraftInstance.installBridge(store, gh(), root, baseUrl)
            assertEquals(
                listOf("fabric-api-0.169.0+26.3.jar", "nordtal-bridge-0.63.0.jar"),
                mods.list()!!.sorted(),
            )
        }
    }

    @Test
    fun aFabricApiSha256MismatchRefusesInstallAndLeavesModsUntouched() {
        writeCatalog("0.169.0+26.3")
        val instance = chosen().apply { resolve(".fabric").mkdirs() }
        val mods = instance.resolve("mods").apply { mkdirs() }

        withFabricMaven("0.169.0+26.3", shaOverride = "0".repeat(64)) { baseUrl ->
            val failure =
                assertThrows<GradleException> {
                    MinecraftInstance.installBridge(store, gh(), root, baseUrl)
                }
            assertTrue(failure.message!!.contains("SHA-256"), failure.message)
            assertEquals(emptyList<String>(), mods.list()!!.toList())
        }
    }

    @Test
    fun anUnreachableFabricMavenNamesTheRequiredVersionInTheError() {
        writeCatalog("0.169.0+26.3")
        val instance = chosen().apply { resolve(".fabric").mkdirs() }
        val mods = instance.resolve("mods").apply { mkdirs() }

        val failure =
            assertThrows<GradleException> {
                MinecraftInstance.installBridge(store, gh(), root, "http://127.0.0.1:1")
            }
        assertTrue(failure.message!!.contains("fabric-api 0.169.0+26.3"), failure.message)
        assertEquals(emptyList<String>(), mods.list()!!.toList())
    }

    @Test
    fun aSecondInstallKeepsTheTokenTheClientAlreadyRead() {
        writeCatalog("0.169.0+26.3")
        val instance = chosen().apply { resolve(".fabric").mkdirs() }
        withFabricMaven("0.169.0+26.3") { baseUrl ->
            MinecraftInstance.installBridge(store, gh(), root, baseUrl)
        }
        val token = settings(instance).getProperty("token")

        MinecraftInstance.installBridge(store, gh("nordtal-bridge-0.64.0.jar"), root, "http://127.0.0.1:1")

        assertEquals(token, settings(instance).getProperty("token"))
        assertEquals(
            listOf("fabric-api-0.169.0+26.3.jar", "nordtal-bridge-0.64.0.jar"),
            instance.resolve("mods").list()!!.sorted(),
        )
    }

    @Test
    fun anOldBridgeModThatCannotBeDeletedStopsTheInstallBeforeTheNewOneIsCopied() {
        writeCatalog("0.169.0+26.3")
        val instance = chosen().apply { resolve(".fabric").mkdirs() }
        val mods = instance.resolve("mods").apply { mkdirs() }
        mods.resolve("nordtal-bridge-0.62.0.jar").writeText("old")
        writeFabricApiJar(mods, "fabric-api-0.169.0+26.3.jar", "0.169.0+26.3")
        mods.setWritable(false)
        val failure =
            try {
                assertThrows<GradleException> { MinecraftInstance.installBridge(store, gh(), root, "http://127.0.0.1:1") }
            } finally {
                mods.setWritable(true)
            }
        assertTrue(failure.message!!.endsWith("Close Minecraft and install the bridge mod again."), failure.message)
        assertEquals(listOf("fabric-api-0.169.0+26.3.jar", "nordtal-bridge-0.62.0.jar"), mods.list()!!.sorted())
    }

    @Test
    fun severalBridgeModsAreAProblemOfTheDescriptionAndNoneIsTheBridge() {
        val instance = chosen().apply { resolve(".fabric").mkdirs() }
        val mods = instance.resolve("mods").apply { mkdirs() }
        mods.resolve("nordtal-bridge-0.62.0.jar").writeText("old")
        mods.resolve("nordtal-bridge-0.63.0.jar").writeText("new")
        val described = MinecraftInstance.describe(store)
        assertNull(described["bridge"])
        assertEquals(
            "mods holds more than one bridge mod: nordtal-bridge-0.62.0.jar, nordtal-bridge-0.63.0.jar. " +
                "Close Minecraft and install the bridge mod again.",
            described["problem"],
        )
    }

    @Test
    fun anInstanceWithoutFabricGetsNoBridgeMod() {
        writeCatalog("0.169.0+26.3")
        val instance = chosen()
        val failure = assertThrows<GradleException> { MinecraftInstance.installBridge(store, gh(), root, "http://127.0.0.1:1") }
        assertTrue(failure.message!!.contains("Fabric"), failure.message)
        assertFalse(instance.resolve("mods").exists())
        assertFalse(ghLog.exists())
    }

    @Test
    fun theDescriptionNamesTheInstanceItsFabricItsBridgeModItsFabricApiAndTheBridgeSettings() {
        writeCatalog("0.169.0+26.3")
        assertEquals(mapOf("instance" to null), MinecraftInstance.describe(store, root))

        val instance = chosen()
        assertEquals(
            mapOf(
                "instance" to instance.absolutePath,
                "fabric" to false,
                "bridge" to null,
                "problem" to null,
                "port" to null,
                "token" to null,
                "fabricApi" to null,
                "fabricApiRequired" to "0.169.0+26.3",
            ),
            MinecraftInstance.describe(store, root),
        )

        instance.resolve(".fabric").mkdirs()
        withFabricMaven("0.169.0+26.3") { baseUrl ->
            MinecraftInstance.installBridge(store, gh(), root, baseUrl)
        }
        val described = MinecraftInstance.describe(store, root)
        assertEquals(true, described["fabric"])
        assertEquals("nordtal-bridge-0.63.0.jar", described["bridge"])
        assertEquals("fabric-api-0.169.0+26.3.jar", described["fabricApi"])
        assertEquals("0.169.0+26.3", described["fabricApiRequired"])
        assertNull(described["problem"])
        assertEquals(29415, described["port"])
        assertEquals(settings(instance).getProperty("token"), described["token"])

        instance.resolve("mods/fabric-api-0.169.0+26.3.jar").delete()
        val missingApi = MinecraftInstance.describe(store, root)
        assertNull(missingApi["fabricApi"])
        assertTrue((missingApi["problem"] as String).contains("fabric-api 0.169.0+26.3"))
    }

    @Test
    fun aFolderThatIsGoneIsDescribedAsNoInstance() {
        chosen().deleteRecursively()
        assertNull(MinecraftInstance.describe(store)["instance"])
    }
}
