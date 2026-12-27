pluginManagement {
    // The Steward UI stack keeps its included build outputs in a Docker volume.
    includeBuild(providers.gradleProperty("buildLogicDir").getOrElse("build-logic"))
    repositories {
        gradlePluginPortal()
        // Fabric Loom, for :bridge-mod.
        maven("https://maven.fabricmc.net/")
    }
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

rootProject.name = "season-2"

// Paper plugins, one per backend server.
include("limbo")
include("smp")

// Velocity plugin on the proxy.
include("proxy")

// Standalone JVM applications.
include("discord-bot")

// Steward: the web interface, its API, the database schema and every run.
include("steward")

// Public live world map webapp for map.nordtal.eu.
include("map")

// The one service allowed to create containers.
include("steward-agent")

// The only process that holds the bank key; only steward reaches it.
include("steward-bunq")

// The wire between steward and the services only it may reach.
include("internal-api")

// The shared kernel every other module stands on: no database, no Adventure, no pack.
include("common")

// The database: access, the season, online, audit, the inboxes, the signal hub and the migrations.
include("database")

// The message system without Adventure: bundles, specs, contexts; the bot and Steward stop here.
include("messages")

// Messages as Adventure components, for Paper and Velocity code only.
include("message-rendering")

include("discord-rendering")

// Glyphs, boss bar and tab list rendering from the resource pack, for the Minecraft plugins only.
include("pack-rendering")

// The wire protocol between the proxy and limbo.
include("limbo-protocol")

// The wire protocol and polygon geometry shared by smp and bridge-mod.
include("area-protocol")

// Shared code that needs a Paper type, shaded into the two Paper plugins.
include("paper-common")

// Every player's name tag as a packet-only text display, shaded into smp.
include("display-tags")

// Where every process's settings come from, and the database and colour settings they share.
include("settings")

// A settings group as an annotated interface, and the schema Steward draws its forms from.
include("spec")

// The architecture rules of CONVENTIONS.md, checked across every module's classes.
include("architecture")

// The local network, driven from IntelliJ or a terminal.
include("dev")

// Replaces the underground of the custom overworld with a generated one, offline on copies of its region files.
include("underground")

// Packs src/ into the resource pack zip.
include("resource-pack")

// Builds the pack's wheel and zip from plain inputs, in the build and later live from the prize list.
include("pack-builder")

// The Fabric mod through which the Nordtal Designer reloads the pack and shows previews in a running client.
include("bridge-mod")

// -PbuildRoot=<dir> moves every build directory under <dir>, so parallel builds in one tree do not collide.
// Never pass it to a delivery build: the Dockerfiles COPY from each module's own `build/`.
val buildRoot = providers.gradleProperty("buildRoot")
if (buildRoot.isPresent) {
    val root = file(buildRoot.get())
    gradle.rootProject {
        allprojects {
            val relativePath = path.removePrefix(":").replace(':', '/')
            layout.buildDirectory.set(
                if (relativePath.isEmpty()) root.resolve("root-project") else root.resolve(relativePath),
            )
        }
    }
}

// Every shipped jar opened the way its host opens it, against a throwaway PostgreSQL.
include("shipped-jars")
