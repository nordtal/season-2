# Border Studio

Isolated Paper 26.3 and Fabric client test harness that records world border scenarios across Vanilla (with Order-Independent Transparency off and on), Mellow, and Complementary Unbound into MP4 clips, contact sheets, and telemetry JSON.

## Layout

- `clip_studio.py`: launches headless Xorg when needed, binds Paper and RCON to `127.0.0.1` on free ports with a per-run RCON password, launches the Fabric client, runs scenarios, and encodes clips.
- `compile_harness.sh`: compiles `server-plugin` and `client-mod` against the local Gradle cache.
- `server-plugin/src/`: Paper helper plugin (`WbDriverPlugin`) that prepares test terrain, border shapes, pillars, and player state.
- `client-mod/src/`: Fabric client mod (`WbClientMod` and `WbClientController`) whose loopback TCP server drives camera motion, screenshots, and framebuffer capture.

## Setup

1. Build the SMP plugin, resource pack, and Fabric Loom client cache in the repository root:

   ```bash
   sh gradlew :smp:assemble :resource-pack:assemble :bridge-mod:compileJava
   ```

   Compiling `:bridge-mod:compileJava` populates `~/.gradle/caches/fabric-loom/26.3/` (`minecraft-client.jar`, `mojang_minecraft_info.json`, and client assets).

2. Populate `cache/` (or set `BORDER_STUDIO_CACHE` to an existing cache directory) with the untracked runtime files:
   - `cache/server/paper-26.3-273.jar`
   - `cache/server/packetevents-spigot-2.14.0.jar`
   - `cache/mods/sodium-fabric-0.9.2+mc26.3.jar`
   - `cache/mods/iris-fabric-1.11.7+mc26.3.jar`
   - `cache/shaderpacks/Mellow v3.5.zip`
   - `cache/shaderpacks/ComplementaryUnbound_r5.10.zip`
   - Optionally `cache/world-cache/` (`world`, `world_nether`, `world_the_end`) to skip initial world generation.

3. Compile the harness plugin and client mod:

   ```bash
   sh tools/border-studio/compile_harness.sh
   ```

## Usage

Run one or more profiles against a built worktree (override the X11 display via `DISPLAY`, defaulting to `:99`):

```bash
DISPLAY=:99 python3 tools/border-studio/clip_studio.py \
  --out /tmp/border-clips \
  --profile vanilla_1080p_oit_off,vanilla_1080p_oit_on,mellow_1080p,complementary_1080p \
  --scenarios all
```

Pass `--worktree <path>` to test another checkout, or pass a comma-separated list of scenario names to `--scenarios`. Worlds, downloaded jars, shader packs, and run directories stay ignored by git.
