import com.github.gradle.node.npm.task.NpmInstallTask
import com.github.gradle.node.npm.task.NpmTask
import com.github.gradle.node.task.NodeTask
import eu.nordtal.season.build.CheckCommentShape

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
}

application.mainClass.set("eu.nordtal.season.map.MapMain")

val frontendDirectory = layout.projectDirectory.dir("frontend")
val frontendDistDirectory = layout.buildDirectory.dir("frontend-dist")
val npcIconsSource = rootProject.layout.projectDirectory.file("resource-pack/src/assets/nordtal/textures/npc/icons.png")
val smpDocumentsDir = rootProject.layout.projectDirectory.dir("smp/src/main/resources/documents/smp")

node {
    version.set("24.22.3")
    download.set(true)
    nodeProjectDir.set(frontendDirectory)
    workDir.set(layout.buildDirectory.dir("nodejs"))
    npmWorkDir.set(layout.buildDirectory.dir("npm"))
    npmInstallCommand.set("ci")
}

tasks.named<NpmInstallTask>("npmInstall") {
    nodeModulesOutputFilter {
        include(".package-lock.json")
    }
}

val copyNpcIcons =
    tasks.register<Copy>("copyNpcIcons") {
        group = "build"
        description = "Copies the NPC symbol sheet from the resource pack into the map frontend."
        from(npcIconsSource)
        into(frontendDirectory.dir("public"))
        rename { "npc-icons.png" }
    }

val viteBuild =
    tasks.register<NpmTask>("viteBuild") {
        group = "build"
        description = "Builds the map frontend with Vite into build/frontend-dist."
        dependsOn(tasks.named("npmInstall"), copyNpcIcons)
        npmCommand.set(listOf("run", "build"))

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
                frontendDirectory.file("tsconfig.test.json"),
            ).withPathSensitivity(PathSensitivity.RELATIVE)
        outputs.dir(frontendDistDirectory)
        outputs.cacheIf { true }

        environment.put("VITE_OUT_DIR", frontendDistDirectory.map { it.asFile.absolutePath })
        inputs.property("viteOutDir", frontendDistDirectory.map { it.asFile.absolutePath })
    }

val viteTest =
    tasks.register<NpmTask>("viteTest") {
        group = "verification"
        description = "Runs the map frontend vitest suite."
        dependsOn(tasks.named("npmInstall"), copyNpcIcons, viteBuild)
        npmCommand.set(listOf("run", "test:unit"))
    }

val conventionsEnforced = findProperty("conventions.enforced")?.toString()?.toBoolean() ?: false

val oxlint =
    tasks.register<NodeTask>("oxlint") {
        group = "verification"
        description = "Lints the map frontend with oxlint type-aware rules."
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

tasks.named<ProcessResources>("processResources") {
    val webDirectory = destinationDir.resolve("web")
    doFirst { webDirectory.deleteRecursively() }
    from(viteBuild) {
        into("web")
    }
    from(smpDocumentsDir) {
        include("milestone-name.json", "objective-name.json")
        into("documents/smp")
    }
}

tasks.named("check") {
    dependsOn(viteTest, oxlint, checkFrontendComments)
}

dependencies {
    compileOnly("org.checkerframework:checker-qual:4.4.0")
    testCompileOnly("org.checkerframework:checker-qual:4.4.0")

    implementation(project(":common"))
    implementation(project(":database"))
    implementation(project(":pack-builder"))
    implementation(libs.javalin)
    implementation(libs.gson)
    implementation(libs.bundles.access.persistence)
    runtimeOnly(libs.postgresql.driver)
    runtimeOnly(libs.logback.classic)

    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}
