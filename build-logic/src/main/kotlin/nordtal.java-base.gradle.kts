// Applies to every module: Java 25, UTF-8, JUnit, the group and the version of the repository.

import eu.nordtal.season.build.CheckSourcesTracked
import eu.nordtal.season.build.RepositoryRootTestInputs
import org.gradle.accessors.dm.LibrariesForLibs
import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.gradle.process.CommandLineArgumentProvider

plugins {
    id("java")
    id("nordtal.conventions")
}

val libs = the<LibrariesForLibs>()

val nettyVersion = libs.versions.netty.get()
val jacksonVersion = libs.versions.jackson.get()
val guavaVersion = libs.versions.guava.get()
val lz4JavaVersion =
    libs.versions.lz4.java
        .get()
val commonsCompressVersion =
    libs.versions.commons.compress
        .get()
val commonsLang3Version =
    libs.versions.commons.lang3
        .get()
val log4jApiVersion =
    libs.versions.log4j.api
        .get()
val plexusUtilsVersion =
    libs.versions.plexus.utils
        .get()

configurations.configureEach {
    resolutionStrategy.eachDependency {
        val id = "${requested.group}:${requested.name}"
        when {
            requested.group == "io.netty" &&
                (requested.version?.startsWith("4.1.") == true || requested.version?.startsWith("4.2.") == true) -> {
                useVersion(nettyVersion)
                because("lifts transitive Netty 4.1 and 4.2 modules to a patched release")
            }

            id == "com.fasterxml.jackson.core:jackson-core" ||
                id == "com.fasterxml.jackson.core:jackson-databind" -> {
                useVersion(jacksonVersion)
                because("lifts transitive Jackson to a patched release")
            }

            id == "com.google.guava:guava" -> {
                useVersion(guavaVersion)
                because("lifts transitive Guava to a patched release")
            }

            id == "at.yawk.lz4:lz4-java" -> {
                useVersion(lz4JavaVersion)
                because("lifts transitive lz4-java to a patched release")
            }

            id == "org.apache.commons:commons-compress" -> {
                useVersion(commonsCompressVersion)
                because("lifts transitive commons-compress to a patched release")
            }

            id == "org.apache.commons:commons-lang3" -> {
                useVersion(commonsLang3Version)
                because("lifts transitive commons-lang3 to a patched release")
            }

            id == "org.apache.logging.log4j:log4j-api" && requested.version?.startsWith("2.") == true -> {
                useVersion(log4jApiVersion)
                because("lifts transitive Log4j 2 API to a patched release")
            }

            id == "org.codehaus.plexus:plexus-utils" && requested.version?.startsWith("3.") == true -> {
                useVersion(plexusUtilsVersion)
                because("lifts transitive Plexus Utils 3 to a patched release")
            }
        }
    }
}

group = "eu.nordtal"

repositories {
    mavenCentral()
}

java {
    toolchain.languageVersion.set(JavaLanguageVersion.of(25))
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release.set(25)
}

dependencies {
    "testImplementation"(platform(libs.junit.bom))
    "testImplementation"(libs.junit.jupiter)
    "testRuntimeOnly"(libs.junit.platform.launcher)
}

// A test that reads a file at the repository root declares it. Otherwise Gradle skips the test after an edit.
val repositoryRootTestInputs =
    extensions.create<RepositoryRootTestInputs>("repositoryRootTestInputs", rootProject.layout.projectDirectory)

// The assembled pack, for modules that declare `resourcePack(project(":resource-pack", "pack"))`.
// Tests find it through the system property `nordtal.pack`.
val resourcePack = configurations.dependencyScope("resourcePack")
val resourcePackFiles =
    configurations.resolvable("resourcePackFiles") {
        extendsFrom(resourcePack.get())
    }

tasks.named<Test>("test") {
    useJUnitPlatform()
    // A failed test prints its message, so a CI log says why without the report.
    testLogging.exceptionFormat = TestExceptionFormat.FULL
    inputs
        .files(repositoryRootTestInputs.files)
        .withPropertyName("repositoryRootTestInputs")
        .withPathSensitivity(PathSensitivity.RELATIVE)
    val pack = resourcePackFiles.map { it.incoming.files }
    inputs
        .files(pack)
        .withPropertyName("resourcePack")
        .withPathSensitivity(PathSensitivity.RELATIVE)
    jvmArgumentProviders.add(
        CommandLineArgumentProvider {
            pack.get().files.map { "-Dnordtal.pack=${it.absolutePath}" }
        },
    )
}

// Read outside the task block, because there the<SourceSetContainer>() would resolve against the task.
val sourceDirectoriesOfEverySourceSet = the<SourceSetContainer>().map { it.allSource.srcDirs }
val repositoryRootDirectory = rootProject.layout.projectDirectory

// Fails on a source file that Git ignores and the local build still compiles (see CheckSourcesTracked).
val checkSourcesTracked =
    tasks.register<CheckSourcesTracked>("checkSourcesTracked") {
        sourceDirectories.from(sourceDirectoriesOfEverySourceSet)
        repositoryRoot.set(repositoryRootDirectory)
    }

tasks.named("check") {
    dependsOn(checkSourcesTracked)
}
