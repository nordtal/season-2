import com.github.gradle.node.npm.task.NpmInstallTask
import com.github.gradle.node.npm.task.NpmTask
import com.github.gradle.node.task.NodeTask
import eu.nordtal.season.build.CheckCommentShape
import net.ltgt.gradle.errorprone.errorprone

// Lifts Jackson pulled by the node-gradle plugin classpath to the catalog's patched 2.23 release.
buildscript {
    dependencies {
        constraints {
            classpath(libs.jackson.core)
            classpath(libs.jackson.databind)
        }
    }
}

plugins {
    id("nordtal.jvm-app")
    alias(libs.plugins.node)
    id("nordtal.plugin-descriptor")
    id("nordtal.message-spec")
}

// Steward's own texts, English only, which the browser renders and an admin may override.
messageSpec {
    specClasses.add("eu.nordtal.season.steward.texts.StewardTexts")
}

// How Steward shows this module's settings; steward-agent reads it out of the jar.
pluginDescriptor {
    followsMessages.set(true)
}

application.mainClass.set("eu.nordtal.season.steward.Steward")

tasks.withType<JavaCompile>().configureEach {
    options.errorprone {
        // Names start() as NullAway's initializer, since Web's app field is set there.
        option(
            "NullAway:KnownInitializers",
            "eu.nordtal.season.steward.Web.start",
        )
        // Credentials.Key maps bytea to byte[] through JDBI's reflection, which accepts nothing else.
        disable("ArrayRecordComponent")
    }
}

// Files outside this module that tests read as text, so an edit to one of them reruns :steward:test.
repositoryRootTestInputs {
    reads("compose.yml")
    reads(".env.example")
    reads("README.md")
    reads("deploy/nordtal.sh")
    reads("deploy/README.md")
    // DiscordAuthTest reads the documented environment beside the setup script.
    reads("deploy/dev.env.example")

    // ApiTypesTest compares the generated TypeScript types with the records, TextTypesTest the texts with the bundle.
    reads("steward/frontend/src/lib/api.gen.ts")
    reads("steward/frontend/src/lib/run-search-terms.gen.ts")
    reads("steward/frontend/src/lib/texts.gen.ts")
    reads("steward/frontend/src/lib/texts.gen.json")
    // SettingTypesTest compares the generated setting groups with every service's specs.
    reads("steward/frontend/src/lib/settings.gen.ts")
    reads("steward/frontend/src/lib/settings.gen.json")

    // DocumentedCommandsTest reads every document that shows a `steward` command.
    reads("steward/README.md")
    reads("deploy/jvm/Dockerfile")
    reads("deploy/jvm/entrypoint.sh")
    reads("steward-agent/README.md")

    // NothingIsGermanTest reads the agent's, steward-bunq's and the internal wire's sources beside this module's own.
    readsTree("steward-agent/src", "steward-bunq/src", "internal-api/src")
    reads("steward-bunq/README.md")
    reads("internal-api/README.md")
    reads("database/src/main/resources/messages/admin/en.properties")

    readsTree("discord-bot/src/main/resources/documents")
    reads("steward/language-rules.json")

    reads("resource-pack/src/pack.png")
    reads("steward/frontend/public/icon.png")
    reads("steward/frontend/public/icon-512.png")
    reads("deploy/caddy/website/icon.png")
    reads("steward/frontend/public/manifest.webmanifest")
    reads("steward/frontend/index.html")

    readsTree("steward/src", "steward/frontend/src")
    // SettingsPageEndToEndTest and RenderedInvariantsEndToEndTest run these scripts with Node.
    reads("steward/frontend/e2e/settings-plugins.ts")
    reads("steward/frontend/e2e/rendered-invariants.ts")
    reads("steward/frontend/e2e/rendered-invariants-audit.ts")
}

// The frontend: a private Node under build/nodejs, built by Vite and packed into the jar under web/.

val frontendDirectory = layout.projectDirectory.dir("frontend")
val frontendDistDirectory = layout.buildDirectory.dir("frontend-dist")

node {
    version.set("24.22.3")
    download.set(true)
    nodeProjectDir.set(frontendDirectory)
    workDir.set(layout.buildDirectory.dir("nodejs"))
    npmWorkDir.set(layout.buildDirectory.dir("npm"))
    // `ci`, not `install`: it installs exactly package-lock.json, so this host and CI resolve the same tree.
    npmInstallCommand.set("ci")
}

// The install's declared output is `.package-lock.json`, not the ~40 000 files of node_modules.
tasks.named<NpmInstallTask>("npmInstall") {
    nodeModulesOutputFilter {
        include(".package-lock.json")
    }
}

val viteBuild =
    tasks.register<NpmTask>("viteBuild") {
        group = "build"
        description = "Builds the Steward frontend with Vite into build/frontend-dist."
        dependsOn(tasks.named("npmInstall"))
        npmCommand.set(listOf("run", "build"))

        // node_modules is not an input: npmInstall owns it.
        inputs.dir(frontendDirectory.dir("src")).withPathSensitivity(PathSensitivity.RELATIVE)
        inputs.dir(frontendDirectory.dir("public")).withPathSensitivity(PathSensitivity.RELATIVE)
        inputs
            .files(
                frontendDirectory.file("package.json"),
                frontendDirectory.file("package-lock.json"),
                frontendDirectory.file("index.html"),
                frontendDirectory.file("vite.config.ts"),
                frontendDirectory.file("tsconfig.json"),
                frontendDirectory.file("tsconfig.app.json"),
                frontendDirectory.file("tsconfig.node.json"),
                frontendDirectory.file("components.json"),
            ).withPathSensitivity(PathSensitivity.RELATIVE)
        outputs.dir(frontendDistDirectory)
        outputs.cacheIf { true }

        // Vite is a separate process, so the output directory is handed over, or `-PbuildRoot` would not move it.
        environment.put("VITE_OUT_DIR", frontendDistDirectory.map { it.asFile.absolutePath })
        inputs.property("viteOutDir", frontendDistDirectory.map { it.asFile.absolutePath })
        // The release the shell names under "Steward"; a release's tag is this version.
        environment.put("VITE_VERSION", project.version.toString())
        inputs.property("version", project.version.toString())
    }

/** The frontend's own tests, on `check`, after viteBuild so a type error comes from the build. */
val viteTest =
    tasks.register<NpmTask>("viteTest") {
        group = "verification"
        description = "Runs the Steward frontend's vitest suite."
        dependsOn(tasks.named("npmInstall"))
        mustRunAfter(viteBuild)
        npmCommand.set(listOf("run", "test"))
        // -PvitestShard=1/2 runs one half of the suite, so CI spreads it over parallel jobs.
        args.set(providers.gradleProperty("vitestShard").map { listOf("--", "--shard=$it") }.orElse(listOf()))

        // setting-rules.test.ts runs the declared rules' shared cases and compares the wording with the database bundle.
        inputs
            .files(
                rootProject.file("settings/src/test/resources/eu/nordtal/season/settings/rule/rule-cases.json"),
                rootProject.file("database/src/main/resources/messages/database/en.properties"),
            ).withPathSensitivity(PathSensitivity.RELATIVE)

        // No declared output, so it runs on every `check`: a cached verdict could report a pass nobody ran.
    }

// The Vite dev server on :5173, proxying /api and /auth to the container; `dev ui` starts it.
tasks.register<NpmTask>("viteDev") {
    group = "application"
    description = "Runs the Steward frontend's Vite dev server."
    dependsOn(tasks.named("npmInstall"))
    npmCommand.set(listOf("run", "dev"))
}

// Formatting of the frontend and of every YAML, Markdown and JSON file in the repository; see .oxfmtrc.json.
val oxfmtCheck =
    tasks.register<NodeTask>("oxfmtCheck") {
        group = "verification"
        description = "Checks the repository's TypeScript, YAML, Markdown and JSON formatting with oxfmt."
        dependsOn(tasks.named("npmInstall"))
        script.set(frontendDirectory.file("node_modules/oxfmt/bin/oxfmt"))
        args.set(listOf("--check", "--threads=2"))
        workingDir.set(rootProject.layout.projectDirectory)
    }

val conventionsEnforced = findProperty("conventions.enforced")?.toString()?.toBoolean() ?: false

val oxlint =
    tasks.register<NodeTask>("oxlint") {
        group = "verification"
        description = "Lints the frontend with oxlint's type-aware rules, warnings as errors."
        dependsOn(tasks.named("npmInstall"))
        script.set(frontendDirectory.file("node_modules/oxlint/bin/oxlint"))
        args.set(listOf("--type-aware", "--deny-warnings", "--threads=2"))
        workingDir.set(frontendDirectory)
        ignoreExitValue.set(!conventionsEnforced)
    }

val checkFrontendComments =
    tasks.register<CheckCommentShape>("checkFrontendComments") {
        sources.from(fileTree(frontendDirectory.dir("src")) { include("**/*.ts", "**/*.tsx", "**/*.css") })
        repositoryRoot.set(rootProject.layout.projectDirectory)
        enforced.set(conventionsEnforced || (findProperty("conventions.comments")?.toString()?.toBoolean() ?: false))
    }

// SettingsPageEndToEndTest and RenderedInvariantsEndToEndTest run frontend/e2e with this Node.
tasks.named<Test>("test") {
    dependsOn(tasks.named("npmInstall"))
    val configuredChromium = providers.environmentVariable("NORDTAL_CHROMIUM").orElse("")
    val playwrightBrowsersPath = providers.environmentVariable("PLAYWRIGHT_BROWSERS_PATH").orElse("")
    val ciEnv = providers.environmentVariable("CI").orElse("")
    val requireBrowserTests = providers.gradleProperty("requireBrowserTests").orElse("false")
    inputs.property("chromium", configuredChromium)
    inputs.property("playwrightBrowsersPath", playwrightBrowsersPath)
    inputs.property("ci", ciEnv)
    inputs.property("requireBrowserTests", requireBrowserTests)
    val resultsDir = reports.junitXml.outputLocation
    val browserTestsSkipped = {
        val dir = resultsDir.get().asFile
        listOf(
            "TEST-eu.nordtal.season.steward.SettingsPageEndToEndTest.xml",
            "TEST-eu.nordtal.season.steward.RenderedInvariantsEndToEndTest.xml",
        ).any { name ->
            val xml = File(dir, name)
            xml.isFile && !xml.readText().contains("""skipped="0"""")
        }
    }
    // Never treat or cache a run whose browser end-to-end tests were skipped.
    outputs.upToDateWhen { !browserTestsSkipped() }
    outputs.doNotCacheIf("browser end-to-end test was skipped") { browserTestsSkipped() }
    val nodeBinary = node.resolvedNodeDir.map { it.file("bin/node").asFile.absolutePath }
    val shots = layout.buildDirectory.dir("e2e-shots").map { it.asFile.absolutePath }
    jvmArgumentProviders.add(
        CommandLineArgumentProvider {
            listOf(
                "-Dsteward.node=${nodeBinary.get()}",
                "-Dsteward.shots=${shots.get()}",
                "-Dsteward.requireBrowserTests=${requireBrowserTests.get()}",
            )
        },
    )
}

tasks.named("check") {
    dependsOn(viteTest, oxfmtCheck, oxlint, checkFrontendComments)
}

// The glyphs a message can name, with their textures, for the translation editor's menu, served under /glyphs/.
val glyphManifest = configurations.dependencyScope("glyphManifest")
val glyphManifestFiles = configurations.resolvable("glyphManifestFiles") { extendsFrom(glyphManifest.get()) }

// Emptying web/ first makes the jar hold exactly the last Vite build, since Vite hashes its file names.
tasks.named<ProcessResources>("processResources") {
    val webDirectory = destinationDir.resolve("web")
    doFirst { webDirectory.deleteRecursively() }
    from(viteBuild) {
        into("web")
    }
    from(glyphManifestFiles) {
        into("web/glyphs")
    }
}

// `:steward:run` takes its environment from the gitignored deploy/dev.env, if present, and never logs it.
// It shares :8080 with `dev ui`. Read through a provider so the configuration cache sees the file change.
val localEnvironment =
    providers
        .fileContents(
            rootProject.layout.projectDirectory.file("deploy/dev.env"),
        ).asText
        .map { text ->
            text
                .lines()
                .map { it.trim() }
                .filter { it.isNotEmpty() && !it.startsWith("#") && it.contains('=') }
                .associate { line ->
                    line.substringBefore('=') to
                        line.substringAfter('=').removeSurrounding("\"").removeSurrounding("'")
                }
        }.orElse(emptyMap())

// Tests compile against classes alone: the resources hold the frontend build, which reads the generated types.
val mainClasses = sourceSets["main"].output.classesDirs
sourceSets.test {
    compileClasspath = files(mainClasses) + configurations["testCompileClasspath"]
}

repositories {
    // Paper's API, for settingSpecs alone.
    maven("https://repo.papermc.io/repository/maven-public/") {
        content { includeGroup("io.papermc.paper") }
    }
}

// The setting specs of every other service, as classes alone: SettingTypes writes the frontend's typed groups from them
// and the preview publishes them. Paper's API is here for the one enum a name tag setting names.
val settingSpecs =
    configurations.dependencyScope("settingSpecs")
val settingSpecClasses =
    configurations.resolvable("settingSpecClasses") {
        extendsFrom(settingSpecs.get())
        isTransitive = false
        attributes {
            attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage.JAVA_RUNTIME))
            attribute(LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE, objects.named(LibraryElements.CLASSES))
        }
    }
sourceSets.test {
    runtimeClasspath += settingSpecClasses.get()
}

// The frontend's API types, its packaged texts and its setting groups, written from the records, the bundles and the
// specs; ApiTypesTest, TextTypesTest and SettingTypesTest hold them.
tasks.register<JavaExec>("generateApiTypes") {
    group = "build"
    description =
        "Writes frontend/src/lib/api.gen.ts, texts.gen.ts, settings.gen.ts and brand.gen.css from steward's records, bundles, tones and every service's specs."
    // Classes only, so the types can be written while the frontend does not build.
    classpath =
        files(
            sourceSets["main"].output.classesDirs,
            sourceSets["test"].output.classesDirs,
            configurations["testRuntimeClasspath"],
            settingSpecClasses,
        )
    mainClass.set("eu.nordtal.season.steward.ApiTypes")
    workingDir = projectDir
}

// The interface against a scratch database and stand-ins, signed in as an invented admin, for looking at pages.
tasks.register<JavaExec>("preview") {
    group = "application"
    description = "Serves Steward on :18180 over a scratch database (--args=\"--dump FILE\" restores one) until stopped."
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("eu.nordtal.season.steward.StewardPreview")
    workingDir = projectDir
    // Steward's own jar carries its texts, as the image's does for the live agent.
    val ownJar = tasks.named<Jar>("jar").flatMap { it.archiveFile }
    inputs.file(ownJar)
    jvmArgumentProviders.add(CommandLineArgumentProvider { listOf("-Dsteward.preview.jar=${ownJar.get().asFile}") })
}

tasks.named<JavaExec>("run") {
    environment(localEnvironment.get())
}

dependencies {
    "glyphManifest"(project(":resource-pack", "glyphManifest"))

    listOf(":smp", ":hunger-games", ":limbo", ":proxy", ":discord-bot", ":paper-common", ":display-tags").forEach {
        "settingSpecs"(project(it))
    }
    "settingSpecs"(libs.paper.api)

    // NullAway's annotations name checker-qual's TypeUseLocation; without it javac warns and -Werror fails.
    compileOnly("org.checkerframework:checker-qual:4.4.0")
    testCompileOnly("org.checkerframework:checker-qual:4.4.0")

    // Javalin's JSON mapper is wired to gson in Web; this repo carries no Jackson outside WebAuthn.
    implementation(libs.javalin)

    // The only Jackson in the repository; `auth/WebAuthn` is the one class that speaks it and hands out Strings.
    implementation(libs.webauthn.server.core)

    // Only for JsonProcessingException, which javac must resolve; the runtime uses the library's own Jackson.
    compileOnly(libs.jackson.core)

    // The settings forms read Spec, whose values are read and written through Gson.
    implementation(libs.gson)
    // A plugin's YAML or JSON file becomes a form, and a save rewrites only the values it changed.
    implementation(libs.snakeyaml)
    implementation(libs.bundles.access.persistence)
    runtimeOnly(libs.postgresql.driver)

    // Web Push, VAPID and aes128gcm; the version catalog says why this library and not the Bouncy Castle fork.
    implementation(libs.webpush)

    // The authenticator app's enrolment QR code, drawn as an SVG path; the codes themselves need only the JDK.
    implementation(libs.qrcodegen)

    // The guarded wire to steward-agent and steward-bunq; the bank SDK and its key stay in steward-bunq.
    implementation(project(":internal-api"))

    // :database takes the driver, JDBI, HikariCP and slf4j compileOnly; the bundle puts them on the runtime path.
    implementation(project(":database"))
    implementation(libs.bundles.access.persistence)
    implementation(libs.postgresql.driver)

    // The one loader, the database group and checks every process shares.
    implementation(project(":settings"))
    implementation(project(":messages"))
    // The bot's own renderer draws the previews of documents, so a preview is what the bot sends.
    implementation(project(":discord-rendering"))
    // The game's own renderer draws the previews of menus.
    implementation(project(":message-rendering"))
    implementation(libs.adventure.api)
    implementation(libs.adventure.minimessage)

    // Without a logging backend every log line disappears.
    runtimeOnly(libs.logback.classic)

    // The shutdown tests count logged warnings.
    testImplementation(libs.logback.classic)
    testImplementation(testFixtures(project(":common")))
    testImplementation(testFixtures(project(":database")))
    testImplementation(testFixtures(project(":settings")))
    // The agent's real routes over a stand-in daemon, which the web tests talk to through the typed client.
    testImplementation(testFixtures(project(":steward-agent")))
    testImplementation(libs.cbor)

    compileOnly(libs.lombok)
    annotationProcessor(libs.lombok)
    testCompileOnly(libs.lombok)
    testAnnotationProcessor(libs.lombok)
}
