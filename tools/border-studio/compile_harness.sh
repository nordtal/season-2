#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "$0")" && pwd)"
CACHE="${GRADLE_USER_HOME:-$HOME/.gradle}/caches"

# 1. Compile WbDriverPlugin
SP_DIR="$ROOT/server-plugin"
rm -rf "$SP_DIR/build"
mkdir -p "$SP_DIR/build/classes"
PAPER_CP=$(find "$CACHE/modules-2/files-2.1/io.papermc.paper/paper-api" \
    "$CACHE/modules-2/files-2.1/com.mojang/brigadier" \
    "$CACHE/modules-2/files-2.1/net.kyori" \
    "$CACHE/modules-2/files-2.1/org.jetbrains/annotations" \
    "$CACHE/modules-2/files-2.1/org.jspecify/jspecify" \
    "$CACHE/modules-2/files-2.1/com.google.guava/guava" \
    "$CACHE/modules-2/files-2.1/net.md-5/bungeecord-chat" \
    "$CACHE/modules-2/files-2.1/org.joml/joml" \
    -name '*.jar' 2>/dev/null | grep -v sources | grep -v javadoc | tr '\n' ':')
javac -cp "$PAPER_CP" \
    -d "$SP_DIR/build/classes" \
    "$SP_DIR/src/main/java/eu/nordtal/wbharness/WbDriverPlugin.java"
cp -r "$SP_DIR/src/main/resources/." "$SP_DIR/build/classes/"
jar cf "$SP_DIR/wb-driver-plugin.jar" -C "$SP_DIR/build/classes" .
echo "Built $SP_DIR/wb-driver-plugin.jar"

# 2. Compile WbClientMod
CM_DIR="$ROOT/client-mod"
rm -rf "$CM_DIR/build"
mkdir -p "$CM_DIR/build/classes"
MC_JAR="$CACHE/fabric-loom/26.3/minecraft-client.jar"
FABRIC_LOADER=$(find "$CACHE/modules-2/files-2.1/net.fabricmc/fabric-loader" -name 'fabric-loader-*.jar' | head -n 1)
MIXIN=$(find "$CACHE/modules-2/files-2.1/net.fabricmc/sponge-mixin" -name 'sponge-mixin-*.jar' | head -n 1)
GSON=$(find "$CACHE/modules-2/files-2.1/com.google.code.gson/gson" -name 'gson-*.jar' | head -n 1)
LWJGL_GL=$(find "$CACHE/modules-2/files-2.1/org.lwjgl/lwjgl-opengl" -name 'lwjgl-opengl-*-natives-linux.jar' -o -name 'lwjgl-opengl-*.jar' | grep -v natives | head -n 1)
JOML=$(find "$CACHE/modules-2/files-2.1/org.joml/joml" -name 'joml-*.jar' | head -n 1)
SLF4J=$(find "$CACHE/modules-2/files-2.1/org.slf4j/slf4j-api" -name 'slf4j-api-*.jar' | head -n 1)
JSPECIFY=$(find "$CACHE/modules-2/files-2.1/org.jspecify/jspecify" -name 'jspecify-*.jar' | head -n 1)
FASTUTIL=$(find "$CACHE/modules-2/files-2.1/it.unimi.dsi/fastutil" -name 'fastutil-*.jar' | head -n 1)
DATAFIXER=$(find "$CACHE/modules-2/files-2.1/com.mojang" -name '*.jar' | grep -v sources | tr '\n' ':')
javac -cp "$MC_JAR:$FABRIC_LOADER:$MIXIN:$GSON:$LWJGL_GL:$JOML:$SLF4J:$JSPECIFY:$FASTUTIL:$DATAFIXER" \
    -d "$CM_DIR/build/classes" \
    "$CM_DIR/src/main/java/eu/nordtal/wbharness/client/WbClientMod.java" \
    "$CM_DIR/src/main/java/eu/nordtal/wbharness/client/WbClientController.java" \
    "$CM_DIR/src/main/java/eu/nordtal/wbharness/client/mixin/MinecraftRenderMixin.java"
cp -r "$CM_DIR/src/main/resources/." "$CM_DIR/build/classes/"
jar cf "$CM_DIR/wb-client-mod.jar" -C "$CM_DIR/build/classes" .
echo "Built $CM_DIR/wb-client-mod.jar"
