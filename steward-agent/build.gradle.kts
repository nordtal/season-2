import java.net.URI
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

plugins {
    id("nordtal.jvm-app")
    // FakeDaemon and the stand-in agent, which steward's tests talk to as well.
    `java-test-fixtures`
    id("nordtal.plugin-descriptor")
}

application.mainClass.set("eu.nordtal.season.stewardagent.StewardAgent")

// The topology tests read these files outside the module as text, so an edit reruns :steward-agent:test.
repositoryRootTestInputs {
    reads("compose.yml")
    reads("deploy/bluemap/render.conf")
    reads("deploy/dev.env.example")
    readsTree("deploy/caddy")
    reads("deploy/jvm/Dockerfile")
    reads("deploy/jvm/entrypoint.sh")
    reads("deploy/minecraft/Dockerfile")
    reads("deploy/minecraft/entrypoint.sh")
    reads(".dockerignore")
    reads(".github/workflows/release.yml")
    reads("gradle/libs.versions.toml")
    reads("smp/src/main/resources/paper-plugin.yml")
    // The portrait glyphs an NPC's own portrait font replaces.
    reads("resource-pack/glyphs.json")
}

dependencies {
    implementation(project(":internal-api"))
    implementation(libs.gson)

    // The process clock.
    implementation(project(":common"))

    // :database takes the driver, JDBI, HikariCP and slf4j as compileOnly, so the bundle adds them.
    implementation(project(":database"))
    implementation(libs.bundles.access.persistence)
    implementation(libs.postgresql.driver)
    implementation(libs.jdbi.postgres)
    implementation(libs.flyway.core)
    runtimeOnly(libs.flyway.postgresql)
    implementation(project(":settings"))
    // The agent builds the resource pack in a child JVM from its own classpath.
    implementation(project(":pack-builder"))

    runtimeOnly(libs.logback.classic)

    testImplementation(testFixtures(project(":database")))
    testImplementation(testFixtures(project(":settings")))
    testImplementation(testFixtures(project(":common")))
    testImplementation(libs.logback.classic)

    testFixturesImplementation(project(":internal-api"))
    testFixturesImplementation(project(":common"))
    testFixturesImplementation(testFixtures(project(":common")))
    testFixturesImplementation(libs.gson)

    compileOnly(libs.lombok)
    annotationProcessor(libs.lombok)
    testCompileOnly(libs.lombok)
    testAnnotationProcessor(libs.lombok)
}

// What the agent builds the resource pack from: the pack without the wheel, the vanilla facts, smp's default prizes
// and smp's documents. The image never downloads the client jar.
val packBase = configurations.dependencyScope("packBase")
val packBaseFiles = configurations.resolvable("packBaseFiles") { extendsFrom(packBase.get()) }
val vanillaFacts = configurations.dependencyScope("vanillaFacts")
val vanillaFactsFiles = configurations.resolvable("vanillaFactsFiles") { extendsFrom(vanillaFacts.get()) }
val wheelPrizes = configurations.dependencyScope("wheelPrizes")
val wheelPrizeFiles = configurations.resolvable("wheelPrizeFiles") { extendsFrom(wheelPrizes.get()) }
val wheelDocuments = configurations.dependencyScope("wheelDocuments")
val wheelDocumentFiles = configurations.resolvable("wheelDocumentFiles") { extendsFrom(wheelDocuments.get()) }
dependencies {
    "packBase"(project(":resource-pack", "packBase"))
    "vanillaFacts"(project(":resource-pack", "vanillaFacts"))
    "wheelPrizes"(project(":smp", "wheelPrizes"))
    "wheelDocuments"(project(":smp", "wheelDocuments"))
}

abstract class DownloadBlueMapCli : DefaultTask() {
    @get:Input
    abstract val version: Property<String>

    @get:Input
    abstract val sha256: Property<String>

    @get:OutputFile
    abstract val outputFile: RegularFileProperty

    @TaskAction
    fun download() {
        val target = outputFile.get().asFile.toPath()
        Files.createDirectories(target.parent)
        val expected = sha256.get()
        if (Files.isRegularFile(target) && sha256Hex(Files.readAllBytes(target)) == expected) {
            return
        }
        val ver = version.get()
        val url =
            URI(
                "https://github.com/BlueMap-Minecraft/BlueMap/releases/download/" +
                    "v$ver/bluemap-$ver-cli.jar",
            ).toURL()
        val bytes = url.openStream().use { it.readBytes() }
        val actual = sha256Hex(bytes)
        check(actual == expected) {
            "BlueMap CLI $ver checksum mismatch: expected $expected, got $actual"
        }
        val temp = target.resolveSibling("bluemap-cli.jar.tmp")
        Files.write(temp, bytes)
        Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING)
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest
            .getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { "%02x".format(it) }
}

val downloadBlueMapCli =
    tasks.register<DownloadBlueMapCli>("downloadBlueMapCli") {
        group = "distribution"
        description = "Downloads and verifies the pinned BlueMap CLI jar for the steward-agent image."
        version.set(libs.versions.bluemap.cli)
        sha256.set("f2e75960982baf86e2da68d162b01277c270528515656d6d66938b46069f008c")
        outputFile.set(layout.buildDirectory.file("bluemap/bluemap-cli.jar"))
    }

// compose.yml, the pinned BlueMap CLI and render config, and the pack inputs are baked into the image.
tasks.named<Sync>("imageContext") {
    dependsOn(downloadBlueMapCli)
    from(rootProject.layout.projectDirectory.file("compose.yml"))
    from(downloadBlueMapCli.flatMap { it.outputFile })
    into("bluemap") { from(rootProject.layout.projectDirectory.file("deploy/bluemap/render.conf")) }
    into("pack/base") { from(packBaseFiles) }
    into("pack") {
        from(vanillaFactsFiles) { rename { "vanilla-facts.zip" } }
        from(wheelPrizeFiles) { rename { "wheel-prizes.json" } }
        from(wheelDocumentFiles)
    }
}
