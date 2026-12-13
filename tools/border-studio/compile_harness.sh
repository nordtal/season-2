#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "$0")" && pwd)"
CACHE="${GRADLE_USER_HOME:-$HOME/.gradle}/caches"
LIBS="$CACHE/modules-2/files-2.1"

command -v javac >/dev/null || { echo "javac is not on PATH. Put the bin directory of JDK 25 on PATH." >&2; exit 1; }
javac_major="$(javac -version 2>&1 | sed -n 's/^javac \([0-9][0-9]*\).*/\1/p')"
[[ "${javac_major:-0}" -ge 25 ]] || {
    echo "javac $javac_major is on PATH. Put the bin directory of JDK 25 on PATH." >&2
    exit 1
}

# Prints the first jar named $2 under $1 in sorted order, without sources, javadoc or natives.
# sed reads to the end of its input, so find never receives SIGPIPE under pipefail.
first_jar() {
    local found
    found="$(find "$1" -name "$2" ! -name '*-sources.jar' ! -name '*-javadoc.jar' ! -name '*natives*' 2>/dev/null \
        | sort | sed -n '1p')" || true
    [[ -n "$found" ]] || {
        echo "No $2 under $1. Run the Gradle build from the README setup first." >&2
        exit 1
    }
    printf '%s\n' "$found"
}

java_sources() {
    find "$1" -name '*.java' | sort
}

# 1. Compile the Paper driver plugin
SP_DIR="$ROOT/server-plugin"
rm -rf "$SP_DIR/build"
mkdir -p "$SP_DIR/build/classes"
PAPER_CP=$(find "$LIBS/io.papermc.paper/paper-api" \
    "$LIBS/com.mojang/brigadier" \
    "$LIBS/net.kyori" \
    "$LIBS/org.jetbrains/annotations" \
    "$LIBS/org.jspecify/jspecify" \
    "$LIBS/com.google.guava/guava" \
    "$LIBS/net.md-5/bungeecord-chat" \
    "$LIBS/org.joml/joml" \
    -name '*.jar' 2>/dev/null | grep -v sources | grep -v javadoc | tr '\n' ':')
mapfile -t sp_sources < <(java_sources "$SP_DIR/src/main/java")
javac -cp "$PAPER_CP" -d "$SP_DIR/build/classes" "${sp_sources[@]}"
cp -r "$SP_DIR/src/main/resources/." "$SP_DIR/build/classes/"
jar cf "$SP_DIR/wb-driver-plugin.jar" -C "$SP_DIR/build/classes" .
echo "Built $SP_DIR/wb-driver-plugin.jar"

# 2. Compile the Fabric client mod
CM_DIR="$ROOT/client-mod"
rm -rf "$CM_DIR/build"
mkdir -p "$CM_DIR/build/classes"
MC_JAR="$CACHE/fabric-loom/26.3/minecraft-client.jar"
FABRIC_LOADER="$(first_jar "$LIBS/net.fabricmc/fabric-loader" 'fabric-loader-*.jar')"
MIXIN="$(first_jar "$LIBS/net.fabricmc/sponge-mixin" 'sponge-mixin-*.jar')"
GSON="$(first_jar "$LIBS/com.google.code.gson/gson" 'gson-*.jar')"
LWJGL_GL="$(first_jar "$LIBS/org.lwjgl/lwjgl-opengl" 'lwjgl-opengl-*.jar')"
JOML="$(first_jar "$LIBS/org.joml/joml" 'joml-*.jar')"
SLF4J="$(first_jar "$LIBS/org.slf4j/slf4j-api" 'slf4j-api-*.jar')"
JSPECIFY="$(first_jar "$LIBS/org.jspecify/jspecify" 'jspecify-*.jar')"
FASTUTIL="$(first_jar "$LIBS/it.unimi.dsi/fastutil" 'fastutil-*.jar')"
DATAFIXER=$(find "$LIBS/com.mojang" -name '*.jar' | grep -v sources | tr '\n' ':')
mapfile -t cm_sources < <(java_sources "$CM_DIR/src/main/java")
javac -cp "$MC_JAR:$FABRIC_LOADER:$MIXIN:$GSON:$LWJGL_GL:$JOML:$SLF4J:$JSPECIFY:$FASTUTIL:$DATAFIXER" \
    -d "$CM_DIR/build/classes" "${cm_sources[@]}"
cp -r "$CM_DIR/src/main/resources/." "$CM_DIR/build/classes/"
jar cf "$CM_DIR/wb-client-mod.jar" -C "$CM_DIR/build/classes" .
echo "Built $CM_DIR/wb-client-mod.jar"
