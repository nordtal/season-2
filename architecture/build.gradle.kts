plugins {
    id("nordtal.java-base")
}

val checkedModules =
    listOf(
        ":common",
        ":database",
        ":messages",
        ":message-rendering",
        ":discord-rendering",
        ":pack-rendering",
        ":pack-builder",
        ":limbo-protocol",
        ":area-protocol",
        ":settings",
        ":spec",
        ":paper-common",
        ":display-tags",
        ":limbo",
        ":hunger-games",
        ":smp",
        ":proxy",
        ":discord-bot",
        ":steward",
        ":steward-agent",
        ":steward-bunq",
        ":internal-api",
        ":dev",
        ":underground",
    )

dependencies {
    testImplementation(libs.archunit.junit6)
    checkedModules.forEach { testRuntimeOnly(project(it)) { isTransitive = false } }
}

// Compiled classes only: a module's jar would pull in its resources, and steward's are the frontend build.
configurations.testRuntimeClasspath {
    attributes {
        attribute(LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE, objects.named(LibraryElements.CLASSES))
    }
}
