# Border Studio

Isolated Paper 26.3 and Fabric client test harness that records world border scenarios across Vanilla (with Order-Independent Transparency off and on), Mellow, and Complementary Unbound into MP4 clips, contact sheets, and telemetry JSON.

## Layout

- `clip_studio.py`: builds the worktree, launches headless Xorg when needed, binds Paper and RCON to `127.0.0.1` on free ports with a per-run RCON password, launches the Fabric client, runs scenarios, and encodes clips. Every invocation uses its own runtime directory under `run/` and removes it at the end after copying the logs to `<out>/logs`.
- `scenarios.py`: the scenarios, each with the mid and far looks at its feature at the end of its clip.
- `provenance.py`: the worktree state, the build steps, the Paper pin and the artifact hashes.
- `compile_harness.sh`: compiles `server-plugin` and `client-mod` against the local Gradle cache.
- `server-plugin/src/`: Paper helper plugin (`WbDriverPlugin`) that prepares test terrain, border shapes, pillars, and player state.
- `client-mod/src/`: Fabric client mod (`WbClientMod` and `WbClientController`) whose loopback TCP server drives camera motion, screenshots, and framebuffer capture.

## Setup

1. Put the `bin` directory of JDK 25 on `PATH`. Gradle can provision JDK 25 itself, but `compile_harness.sh` and `clip_studio.py` call the bare `javac` and `java`, and a different JDK on `PATH` fails the build or the launch.

2. Build the Fabric Loom client cache once in the repository root:

   ```bash
   sh gradlew :bridge-mod:compileJava
   ```

   Compiling `:bridge-mod:compileJava` populates `~/.gradle/caches/fabric-loom/26.3/` (`minecraft-client.jar`, `mojang_minecraft_info.json`, and client assets). `clip_studio.py` builds the SMP plugin, the resource pack and the harness jars itself on every run.

3. Populate `cache/` (or set `BORDER_STUDIO_CACHE` to an existing cache directory) with the untracked runtime files:
   - `cache/server/packetevents-spigot-2.14.0.jar`
   - `cache/mods/sodium-fabric-0.9.2+mc26.3.jar`
   - `cache/mods/iris-fabric-1.11.7+mc26.3.jar`
   - `cache/shaderpacks/Mellow v3.5.zip`
   - `cache/shaderpacks/ComplementaryUnbound_r5.10.zip`
   - Optionally `cache/world-cache/` (`world`, `world_nether`, `world_the_end`) to skip initial world generation.

   The Paper jar is not part of this list. `clip_studio.py` reads the Paper pin from `gradle/libs.versions.toml` of the worktree and downloads that build into `cache/server/` when it is missing. It checks the SHA-256 that the PaperMC fill API gives for it.

## Usage

Run one or more profiles against a worktree (override the X11 display via `DISPLAY`, defaulting to `:99`):

```bash
DISPLAY=:99 python3 tools/border-studio/clip_studio.py \
  --out /tmp/border-clips \
  --profile vanilla_1080p_oit_off,vanilla_1080p_oit_on,mellow_1080p,complementary_1080p \
  --scenarios all
```

Before it records, `clip_studio.py` runs `sh gradlew :smp:assemble :resource-pack:assemble` and `bash tools/border-studio/compile_harness.sh` in the worktree. It refuses a worktree with uncommitted changes unless you pass `--allow-dirty`.

To compile only the harness plugin and client mod, run `bash tools/border-studio/compile_harness.sh`. The script needs Bash, so `sh` does not work.

Every `summary.json` has a `provenance` entry with the worktree commit, the dirty flag, the Paper build and the SHA-256 of the SMP jar, the resource pack, both harness jars, the Paper jar and both shader packs.

Pass `--worktree <path>` to test another checkout, or pass a comma-separated list of scenario names to `--scenarios`. An unknown scenario name stops the run before anything launches. Scenarios other than the two distance sweeps (`10_distance_lod_grounded`, `10b_distance_lod_flight`) and `14_detail_distance_walk` end their clip with a mid look (about 30 blocks) and a far look (about 75 blocks) at their feature, from a point inside the border. A small border caps the distance, and the summary lists the distance each look reached. Worlds, downloaded jars, shader packs, and run directories stay ignored by git.
