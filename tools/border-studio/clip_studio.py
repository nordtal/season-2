#!/usr/bin/env python3
"""
Nordtal World Border Test Stack & Clip Studio on worker host (RX 5700 XT, Xorg :99).
Runs an isolated Paper 26.3 + Fabric 26.3 client, drives real gameplay scenarios,
records H.264 MP4 clips + keyframe contact sheets + telemetry JSON.
"""

import argparse
import glob
import json
import math
import os
import secrets
import shutil
import socket
import struct
import subprocess
import time
from pathlib import Path

HARNESS_DIR = Path(__file__).resolve().parent
BASE_CACHE = Path(os.environ.get("BORDER_STUDIO_CACHE", str(HARNESS_DIR / "cache")))
SERVER_PLUGIN_JAR = HARNESS_DIR / "server-plugin" / "wb-driver-plugin.jar"
CLIENT_MOD_JAR = HARNESS_DIR / "client-mod" / "wb-client-mod.jar"
MODS_DIR = BASE_CACHE / "mods"
SHADERS_DIR = BASE_CACHE / "shaderpacks"
SERVER_DIR = BASE_CACHE / "server"
WORLD_CACHE_DIR = BASE_CACHE / "world-cache"

GRADLE_CACHE = Path(os.environ.get("GRADLE_USER_HOME", str(Path.home() / ".gradle"))) / "caches"
MC_INFO_JSON = GRADLE_CACHE / "fabric-loom" / "26.3" / "mojang_minecraft_info.json"
MC_CLIENT_JAR = GRADLE_CACHE / "fabric-loom" / "26.3" / "minecraft-client.jar"
MC_ASSETS_DIR = GRADLE_CACHE / "fabric-loom" / "assets"

DISPLAY = os.environ.get("DISPLAY", ":99")


def pick_free_port() -> int:
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as s:
        s.bind(("127.0.0.1", 0))
        return int(s.getsockname()[1])

COMPLEMENTARY_ZIP = "ComplementaryUnbound_r5.10.zip"
MELLOW_ZIP = "Mellow v3.5.zip"
SODIUM_JAR = "sodium-fabric-0.9.2+mc26.3.jar"
IRIS_JAR = "iris-fabric-1.11.7+mc26.3.jar"
PACKETEVENTS_JAR = "packetevents-spigot-2.14.0.jar"
PAPER_JAR = "paper-26.3-273.jar"

PROFILES = {
    "vanilla_1080p_oit_off": {"width": 1920, "height": 1080, "sodium_iris": False, "shader": None, "oit": False},
    "vanilla_1080p_oit_on": {"width": 1920, "height": 1080, "sodium_iris": False, "shader": None, "oit": True},
    "sodium_iris_1080p_off": {"width": 1920, "height": 1080, "sodium_iris": True, "shader": None, "oit": False},
    "mellow_1080p": {"width": 1920, "height": 1080, "sodium_iris": True, "shader": MELLOW_ZIP, "oit": False},
    "complementary_1080p": {"width": 1920, "height": 1080, "sodium_iris": True, "shader": COMPLEMENTARY_ZIP, "oit": False},
}

WORLD_TO_DIM = {
    "world": "minecraft:overworld",
    "world_nether": "minecraft:the_nether",
    "world_the_end": "minecraft:the_end",
}


def log(msg: str) -> None:
    print(f"[{time.strftime('%H:%M:%S')}] {msg}", flush=True)


def check_glx_hardware() -> tuple[bool, str]:
    env = os.environ.copy()
    env["DISPLAY"] = DISPLAY
    try:
        out = subprocess.check_output(["glxinfo", "-B"], env=env, stderr=subprocess.STDOUT, text=True, timeout=10)
    except Exception as e:
        return False, str(e)
    for line in out.splitlines():
        if line.strip().startswith("OpenGL renderer string:"):
            r = line.split(":", 1)[1].strip()
            if r and "llvmpipe" not in r.lower() and "softpipe" not in r.lower():
                return True, r
            return False, f"software renderer: {r}"
    return False, "no renderer"


def ensure_xorg(logs_dir: Path) -> tuple[subprocess.Popen | None, str]:
    ok, info = check_glx_hardware()
    if ok:
        log(f"Xorg {DISPLAY} already active: {info}")
        return None, info
    cards = sorted(glob.glob("/dev/dri/card*"))
    if not cards:
        raise RuntimeError("No /dev/dri/card* device found")
    card = cards[0]
    logs_dir.mkdir(parents=True, exist_ok=True)
    xorg_conf = HARNESS_DIR / "xorg-auto.conf"
    xorg_conf.write_text(f"""Section "Device"
    Identifier "amdgpu"
    Driver "modesetting"
    Option "kmsdev" "{card}"
    Option "AccelMethod" "glamor"
EndSection

Section "Screen"
    Identifier "screen0"
    Device "amdgpu"
    DefaultDepth 24
    SubSection "Display"
        Depth 24
        Modes "1920x1080" "1280x720"
    EndSubSection
EndSection
""", encoding="utf-8")
    xorg_log = logs_dir / "xorg.log"
    cmd = ["Xorg", DISPLAY, "-seat", "seat-headless", "-config", str(xorg_conf),
           "-logfile", str(xorg_log), "-noreset", "-nolisten", "tcp"]
    log(f"Starting headless Xorg on {DISPLAY} using {card} ...")
    proc = subprocess.Popen(cmd, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    for _ in range(25):
        time.sleep(0.4)
        if proc.poll() is not None:
            tail = xorg_log.read_text(errors="replace")[-1500:] if xorg_log.exists() else ""
            raise RuntimeError(f"Xorg exited early (rc={proc.returncode}):\n{tail}")
        ok, info = check_glx_hardware()
        if ok:
            log(f"Hardware Xorg ready on {DISPLAY}: {info}")
            return proc, info
    proc.terminate()
    raise RuntimeError("Timed out waiting for Xorg")


class RconClient:
    def __init__(self, host: str, port: int, password: str, timeout: float = 15.0):
        self.host, self.port, self.password, self.timeout = host, port, password, timeout
        self.sock: socket.socket | None = None
        self.req_id = 1

    def connect(self) -> None:
        s = socket.create_connection((self.host, self.port), timeout=self.timeout)
        s.settimeout(self.timeout)
        self.sock = s
        self._send(3, self.password)
        rid, _, _ = self._recv()
        if rid == -1:
            raise RuntimeError("RCON auth failed")

    def _send(self, ptype: int, payload: str) -> int:
        assert self.sock is not None
        rid = self.req_id
        self.req_id += 1
        body = payload.encode("utf-8") + b"\x00\x00"
        self.sock.sendall(struct.pack("<iii", len(body) + 8, rid, ptype) + body)
        return rid

    def _recv_exact(self, n: int) -> bytes:
        assert self.sock is not None
        buf = bytearray()
        while len(buf) < n:
            chunk = self.sock.recv(n - len(buf))
            if not chunk:
                raise ConnectionError("RCON closed")
            buf.extend(chunk)
        return bytes(buf)

    def _recv(self) -> tuple[int, int, str]:
        (length,) = struct.unpack("<i", self._recv_exact(4))
        data = self._recv_exact(length)
        rid, ptype = struct.unpack("<ii", data[:8])
        return rid, ptype, data[8:-2].decode("utf-8", errors="replace")

    def cmd(self, command: str) -> str:
        self._send(2, command)
        _, _, resp = self._recv()
        return resp

    def close(self) -> None:
        if self.sock:
            try:
                self.sock.close()
            except Exception:
                pass
            self.sock = None


class ClientControl:
    def __init__(self, port: int):
        self.port = port
        self.sock: socket.socket | None = None
        self.rfile = None

    def wait_and_connect(self, timeout: float = 90.0, proc: subprocess.Popen | None = None, log_file: Path | None = None) -> None:
        deadline = time.time() + timeout
        while time.time() < deadline:
            if proc is not None and proc.poll() is not None:
                tail = log_file.read_text(errors="replace")[-2500:] if log_file and log_file.exists() else ""
                raise RuntimeError(f"Client exited early (rc={proc.returncode}):\n{tail}")
            try:
                s = socket.create_connection(("127.0.0.1", self.port), timeout=5.0)
                s.settimeout(120.0)
                self.sock = s
                self.rfile = s.makefile("r", encoding="utf-8")
                return
            except OSError:
                time.sleep(0.4)
        raise TimeoutError(f"Client control port {self.port} timeout")

    def call(self, obj: dict) -> dict:
        assert self.sock is not None and self.rfile is not None
        self.sock.sendall((json.dumps(obj) + "\n").encode("utf-8"))
        line = self.rfile.readline()
        if not line:
            raise ConnectionError("Client socket closed")
        resp = json.loads(line)
        if not resp.get("ok"):
            raise RuntimeError(f"Client op {obj.get('op')} failed: {resp}")
        return resp

    def close(self) -> None:
        if self.sock:
            try:
                self.sock.close()
            except Exception:
                pass
            self.sock = None


class ClipRecorder:
    """Records Minecraft's framebuffer via WbClientController into MP4 and a 3x2 contact sheet."""

    default_ctrl: ClientControl | None = None

    def __init__(self, out_mp4: Path, width: int = 1920, height: int = 1080, fps: int = 25, ctrl: ClientControl | None = None):
        self.out_mp4 = out_mp4
        self.width = width
        self.height = height
        self.fps = fps
        self.ctrl = ctrl or ClipRecorder.default_ctrl

    def start(self) -> None:
        self.out_mp4.parent.mkdir(parents=True, exist_ok=True)
        assert self.ctrl is not None, "ClipRecorder requires an active ClientControl"
        self.ctrl.call({"op": "record_start", "path": str(self.out_mp4), "fps": self.fps})
        time.sleep(0.1)

    def stop(self, sheet_cols: int = 3, sheet_rows: int = 2) -> Path:
        assert self.ctrl is not None
        self.ctrl.call({"op": "record_stop"})

        sheet_png = self.out_mp4.with_suffix(".sheet.png")
        n_frames = sheet_cols * sheet_rows
        # Probe duration to evenly sample n_frames
        probe = subprocess.run(
            ["ffprobe", "-v", "error", "-show_entries", "format=duration", "-of", "csv=p=0", str(self.out_mp4)],
            capture_output=True, text=True, check=False,
        )
        dur = max(0.5, float(probe.stdout.strip() or "2.0"))
        sample_fps = max(0.1, n_frames / max(dur, 0.5))
        subprocess.run(
            [
                "ffmpeg", "-y", "-loglevel", "error",
                "-i", str(self.out_mp4),
                "-vf", f"fps={sample_fps:.4f},scale=426:240,tile={sheet_cols}x{sheet_rows}",
                "-frames:v", "1",
                str(sheet_png),
            ],
            check=False,
        )
        return sheet_png


def find_artifacts(worktree: Path) -> tuple[Path, Path]:
    smp_jars = [j for j in sorted((worktree / "smp/build/libs").glob("smp-*.jar")) if not j.name.endswith("-plain.jar")]
    pack_zips = sorted((worktree / "resource-pack/build/distributions").glob("nordtal-resource-pack-*.zip"))
    if not smp_jars or not pack_zips:
        raise FileNotFoundError(f"Missing build artifacts in {worktree}")
    return smp_jars[-1], pack_zips[-1]


def stop_process(proc: subprocess.Popen) -> None:
    if proc.poll() is not None:
        return
    proc.terminate()
    try:
        proc.wait(timeout=10)
    except subprocess.TimeoutExpired:
        proc.kill()
        proc.wait(timeout=5)


def start_paper(
    smp_jar: Path, run_root: Path, server_port: int, rcon_port: int, rcon_pass: str
) -> tuple[subprocess.Popen, RconClient, dict]:
    srv_dir = run_root / "paper-run"
    srv_dir.mkdir(parents=True, exist_ok=True)
    plugins_dir = srv_dir / "plugins"
    plugins_dir.mkdir(exist_ok=True)
    if WORLD_CACHE_DIR.exists():
        for wn in ["world", "world_nether", "world_the_end"]:
            src, dst = WORLD_CACHE_DIR / wn, srv_dir / wn
            if src.exists() and not dst.exists():
                shutil.copytree(src, dst)
    shutil.copy2(SERVER_DIR / PACKETEVENTS_JAR, plugins_dir / PACKETEVENTS_JAR)
    shutil.copy2(SERVER_PLUGIN_JAR, plugins_dir / "wb-driver-plugin.jar")
    (srv_dir / "eula.txt").write_text("eula=true\n", encoding="utf-8")
    (srv_dir / "server.properties").write_text(f"""online-mode=false
server-ip=127.0.0.1
white-list=false
enforce-whitelist=false
server-port={server_port}
enable-rcon=true
rcon.port={rcon_port}
rcon.password={rcon_pass}
level-seed=-4242424242
gamemode=creative
difficulty=peaceful
spawn-monsters=false
spawn-animals=false
spawn-npcs=false
pvp=false
allow-flight=true
view-distance=12
simulation-distance=12
max-players=4
motd=Nordtal Border Clip Studio
""", encoding="utf-8")

    log_file = srv_dir / "server.log"
    cmd = ["java", "-Xms2G", "-Xmx2G", "-XX:+UseG1GC", f"-Dwb.smpJar={smp_jar}", "-jar", str(SERVER_DIR / PAPER_JAR), "--nogui"]
    log(f"Starting Paper 26.3 on 127.0.0.1:{server_port} (RCON :{rcon_port}) ...")
    with open(log_file, "w", encoding="utf-8") as lf:
        proc = subprocess.Popen(cmd, cwd=str(srv_dir), stdin=subprocess.PIPE, stdout=lf, stderr=subprocess.STDOUT)

    rcon = RconClient("127.0.0.1", rcon_port, rcon_pass)
    try:
        deadline = time.time() + 120.0
        while time.time() < deadline:
            if proc.poll() is not None:
                raise RuntimeError(f"Paper exited early:\n{log_file.read_text(errors='replace')[-2000:]}")
            try:
                rcon.connect()
                break
            except Exception:
                time.sleep(0.8)
        else:
            raise TimeoutError("Paper RCON timeout")

        for _ in range(30):
            if "wb borderEnabled=" in rcon.cmd("wb status"):
                break
            time.sleep(0.4)

        prep = rcon.cmd("wb prep_world")
        log(f"prep_world: {prep.strip()}")
        coords = {"owY": 72, "nY": 64, "eY": 64}
        for tok in prep.split():
            if "=" in tok:
                k, v = tok.split("=", 1)
                if k in coords:
                    coords[k] = int(v)
        rcon.cmd("wb preload world 12 0 8")
        rcon.cmd("wb preload world_nether 12 0 6")
        rcon.cmd("wb preload world_the_end 12 0 6")
        return proc, rcon, coords
    except Exception:
        rcon.close()
        stop_process(proc)
        raise


def build_client_classpath() -> str:
    with open(MC_INFO_JSON) as f:
        info = json.load(f)
    cache = GRADLE_CACHE / "modules-2" / "files-2.1"
    jars = [str(MC_CLIENT_JAR)]
    seen = set(jars)
    for grp, art, ver in [
        ("org.ow2.asm", "asm", "9.10.1"),
        ("org.ow2.asm", "asm-analysis", "9.10.1"),
        ("org.ow2.asm", "asm-commons", "9.10.1"),
        ("org.ow2.asm", "asm-tree", "9.10.1"),
        ("org.ow2.asm", "asm-util", "9.10.1"),
        ("net.fabricmc", "sponge-mixin", "0.17.5+mixin.0.8.7"),
        ("net.fabricmc", "fabric-loader", "0.20.1"),
    ]:
        matches = glob.glob(f"{cache}/{grp}/{art}/{ver}/*/{art}-{ver}.jar")
        if matches and matches[0] not in seen:
            jars.append(matches[0])
            seen.add(matches[0])
    for lib in info["libraries"]:
        rules = lib.get("rules")
        if rules:
            allow = False
            for r in rules:
                os_name = r.get("os", {}).get("name")
                if os_name is None or os_name == "linux":
                    allow = r["action"] == "allow"
            if not allow:
                continue
        parts = lib["name"].split(":")
        grp, art, ver = parts[0], parts[1], parts[2]
        cls = parts[3] if len(parts) > 3 else None
        jar_name = f"{art}-{ver}-{cls}.jar" if cls else f"{art}-{ver}.jar"
        matches = glob.glob(f"{cache}/{grp}/{art}/{ver}/*/{jar_name}")
        if matches and matches[0] not in seen:
            jars.append(matches[0])
            seen.add(matches[0])
    return ":".join(jars)


def start_client(
    profile_name: str, pack_zip: Path, run_root: Path, server_port: int, control_port: int
) -> tuple[subprocess.Popen, ClientControl, dict]:
    prof = PROFILES[profile_name]
    run_dir = run_root / f"client-{profile_name}"
    if run_dir.exists():
        shutil.rmtree(run_dir)
    for d in ["mods", "resourcepacks", "shaderpacks", "config"]:
        (run_dir / d).mkdir(parents=True)
    shutil.copy2(CLIENT_MOD_JAR, run_dir / "mods" / "wb-client-mod.jar")
    if prof["sodium_iris"]:
        shutil.copy2(MODS_DIR / SODIUM_JAR, run_dir / "mods" / SODIUM_JAR)
        shutil.copy2(MODS_DIR / IRIS_JAR, run_dir / "mods" / IRIS_JAR)
        shutil.copy2(SHADERS_DIR / MELLOW_ZIP, run_dir / "shaderpacks" / MELLOW_ZIP)
        shutil.copy2(SHADERS_DIR / COMPLEMENTARY_ZIP, run_dir / "shaderpacks" / COMPLEMENTARY_ZIP)
        (run_dir / "shaderpacks" / f"{COMPLEMENTARY_ZIP}.txt").write_text("SHADER_STYLE=4\n", encoding="utf-8")
        (run_dir / "config" / "iris.properties").write_text(
            f"enableShaders={'true' if prof['shader'] else 'false'}\n"
            f"shaderPack={prof['shader'] or ''}\n"
            f"disableUpdateMessage=true\n",
            encoding="utf-8",
        )
    shutil.copy2(pack_zip, run_dir / "resourcepacks" / "nordtal-pack.zip")
    (run_dir / "options.txt").write_text(f"""version:4671
invertYMouse:false
mouseSensitivity:0.5
fov:0.0
gamma:0.5
renderDistance:12
simulationDistance:12
entityDistanceScaling:1.0
guiScale:0
particles:0
maxFps:120
inactivityFpsLimit:"minimized"
graphicsPreset:custom
improvedTransparency:{'true' if prof['oit'] else 'false'}
ao:true
prioritizeChunkUpdates:0
biomeBlendRadius:2
renderClouds:"true"
resourcePacks:["vanilla","file/nordtal-pack.zip"]
incompatibleResourcePacks:[]
lastServer:127.0.0.1:{server_port}
lang:en_us
fullscreen:false
enableVsync:false
pauseOnLostFocus:false
onboardAccessibility:false
skipMultiplayerWarning:true
joinedFirstServer:true
soundCategory_master:0.0
preferredGraphicsBackend:opengl
""", encoding="utf-8")

    env = os.environ.copy()
    env["DISPLAY"] = DISPLAY
    env["vblank_mode"] = "0"
    env["MALLOC_ARENA_MAX"] = "2"
    log_file = run_dir / "client.log"
    with open(MC_INFO_JSON) as f:
        asset_index = str(json.load(f).get("assetIndex", {}).get("id", "34"))
    cmd = [
        "java", "-Xms4G", "-Xmx4G", "-XX:+UseG1GC", "-XX:MaxGCPauseMillis=10",
        f"-Dwb.controlPort={control_port}", "-Dfabric.skipMcProvider=false",
        "-cp", build_client_classpath(), "net.fabricmc.loader.impl.launch.knot.KnotClient",
        "--version", "26.3", "--accessToken", "0", "--username", "WbTester",
        "--uuid", "00000000-0000-3000-8000-000000000002", "--userType", "legacy",
        "--gameDir", str(run_dir), "--assetsDir", str(MC_ASSETS_DIR), "--assetIndex", asset_index,
        "--width", str(prof["width"]), "--height", str(prof["height"]),
        "--quickPlayMultiplayer", f"127.0.0.1:{server_port}",
    ]
    log(f"Launching MC 26.3 client [{profile_name}] ...")
    with open(log_file, "w", encoding="utf-8") as lf:
        proc = subprocess.Popen(cmd, cwd=str(run_dir), env=env, stdout=lf, stderr=subprocess.STDOUT)
    ctrl = ClientControl(control_port)
    try:
        ctrl.wait_and_connect(timeout=120.0, proc=proc, log_file=log_file)

        deadline = time.time() + 120.0
        status = {}
        while time.time() < deadline:
            if proc.poll() is not None:
                raise RuntimeError(f"Client exited early:\n{log_file.read_text(errors='replace')[-2500:]}")
            status = ctrl.call({"op": "status"})
            if status.get("inWorld"):
                break
            time.sleep(0.4)
        else:
            raise TimeoutError("Client did not enter world")
        ctrl.call({"op": "set_hud", "hidden": True})
        log(f"Client ready: {status.get('glRenderer')} {status.get('fbWidth')}x{status.get('fbHeight')} OIT={status.get('improvedTransparency')} shader={status.get('irisPackName')}")
        return proc, ctrl, status
    except Exception:
        ctrl.close()
        stop_process(proc)
        raise


def tp_and_settle(rcon: RconClient, ctrl: ClientControl, world: str, x: float, y: float, z: float, yaw: float, pitch: float, flying: bool = False) -> None:
    rcon.cmd(f"wb tp {world} {x} {y} {z} {yaw} {pitch} {'true' if flying else 'false'}")
    expected_dim = WORLD_TO_DIM[world]
    deadline = time.monotonic() + 12.0
    while time.monotonic() < deadline:
        st = ctrl.call({"op": "status"})
        if st.get("world") == expected_dim and math.hypot(st.get("x", 0) - x, st.get("z", 0) - z) <= 2.5:
            break
        time.sleep(0.15)
    else:
        raise TimeoutError(f"Teleport to {world} ({x}, {y}, {z}) timed out")
    settled = ctrl.call({
        "op": "wait_chunks", "timeoutMs": 15000, "minFrames": 15, "minSettleMs": 450,
        "expectedWorld": expected_dim, "expectedX": x, "expectedY": y, "expectedZ": z,
        "yaw": yaw, "pitch": pitch, "expectedMinDisplays": 1,
    })
    if settled.get("timedOut"):
        raise TimeoutError(f"Chunk settle timed out at {world} ({x}, {y}, {z}): {settled}")


def run_scenarios(rcon: RconClient, ctrl: ClientControl, coords: dict, out_dir: Path, selected: list[str]) -> dict:
    ClipRecorder.default_ctrl = ctrl
    owY, nY, eY = coords["owY"], coords["nY"], coords["eY"]
    results = {}

    def want(name: str) -> bool:
        return "all" in selected or name in selected

    # 1. Square corner + close-up animation check
    if want("01_square_corner_anim"):
        log("Scenario 01: Square corner & close-up animation ...")
        rcon.cmd("wb bypass true")
        rcon.cmd("wb gamemode creative")
        rcon.cmd("wb shape corner_square")
        rcon.cmd("wb on")
        tp_and_settle(rcon, ctrl, "world", 193.5, owY, 0.5, -135.0, 2.0, False)
        rec = ClipRecorder(out_dir / "01_square_corner_anim.mp4")
        rec.start()
        # Hold still facing NE corner (200.5, -5.5) for 2s to measure animation smoothness / zero twitching
        ctrl.call({"op": "motion", "durationMs": 2000, "startYaw": -135.0, "endYaw": -135.0, "startPitch": 2.0, "endPitch": 2.0})
        # Step right up close to the 90-degree corner (stays inside!) and inspect the mitered join
        tp_and_settle(rcon, ctrl, "world", 198.2, owY, -3.2, -135.0, 2.0, False)
        ctrl.call({"op": "motion", "durationMs": 1800, "startYaw": -120.0, "endYaw": -150.0, "startPitch": 2.0, "endPitch": -6.0})
        sheet = rec.stop()
        shot = ctrl.call({"op": "screenshot", "path": str(out_dir / "01_square_corner_closeup.png"), "yaw": -135.0, "pitch": 0.0})
        results["01_square_corner_anim"] = {"mp4": str(rec.out_mp4), "sheet": str(sheet), "closeup": shot["path"]}

    # 2. L-polygon concave notch & convex corners
    if want("02_polygon_l_concave"):
        log("Scenario 02: L-polygon concave notch & corners ...")
        rcon.cmd("wb bypass true")
        rcon.cmd("wb gamemode creative")
        rcon.cmd("wb shape polygon_l")
        rcon.cmd("wb on")
        # Stand inside the L looking directly at the 90-degree concave notch at (195.5, 0.5)
        tp_and_settle(rcon, ctrl, "world", 191.5, owY, -3.5, -45.0, 2.0, False)
        rec = ClipRecorder(out_dir / "02_polygon_l_concave.mp4")
        rec.start()
        ctrl.call({"op": "motion", "durationMs": 2400, "startYaw": -65.0, "endYaw": -25.0, "startPitch": 2.0, "endPitch": -5.0})
        tp_and_settle(rcon, ctrl, "world", 193.5, owY, -1.5, -45.0, 2.0, False)
        ctrl.call({"op": "motion", "durationMs": 1600, "startYaw": -35.0, "endYaw": -55.0, "startPitch": 2.0, "endPitch": 2.0})
        sheet = rec.stop()
        shot = ctrl.call({"op": "screenshot", "path": str(out_dir / "02_polygon_l_notch.png"), "yaw": -45.0, "pitch": 2.0})
        results["02_polygon_l_concave"] = {"mp4": str(rec.out_mp4), "sheet": str(sheet), "closeup": shot["path"]}

    # 3. Diagonal irregular polygon (non-integer edge lengths, acute/obtuse/reflex vertices)
    if want("03_polygon_diag"):
        log("Scenario 03: Diagonal irregular polygon ...")
        rcon.cmd("wb bypass true")
        rcon.cmd("wb gamemode creative")
        rcon.cmd("wb shape polygon_diag")
        rcon.cmd("wb on")
        tp_and_settle(rcon, ctrl, "world", 188.5, owY, 2.5, -135.0, 2.0, False)
        rec = ClipRecorder(out_dir / "03_polygon_diag.mp4")
        rec.start()
        ctrl.call({"op": "motion", "durationMs": 3200, "startYaw": -145.0, "endYaw": -45.0, "startPitch": 2.0, "endPitch": -4.0})
        ctrl.call({"op": "motion", "durationMs": 2000, "startYaw": -45.0, "endYaw": -110.0, "startPitch": -4.0, "endPitch": 2.0, "forward": True})
        sheet = rec.stop()
        # Move right inside the diagonal vertex at (204.5, -4.5) where two diagonal edges meet at an acute corner!
        tp_and_settle(rcon, ctrl, "world", 200.5, owY, -4.5, -90.0, 2.0, False)
        shot = ctrl.call({"op": "screenshot", "path": str(out_dir / "03_polygon_diag_closeup.png"), "yaw": -90.0, "pitch": 2.0})
        results["03_polygon_diag"] = {"mp4": str(rec.out_mp4), "sheet": str(sheet), "closeup": shot["path"]}

    # 4. Pillaring up right in front of the border (1 block inside at x=199) + standing on pillar & moving!
    if want("04_pillar_build_and_move"):
        log("Scenario 04: Pillaring up right at border (x=199) & moving ...")
        rcon.cmd("wb bypass true")
        rcon.cmd("wb gamemode creative")
        rcon.cmd("wb shape square")
        rcon.cmd("wb on")
        rcon.cmd("wb pillar 199 0 0")
        rcon.cmd("wb pillar 199 1 0")
        rcon.cmd("wb pillar 199 -1 0")
        # First record a fixed viewpoint BEFORE building the pillar (proof of before/after invariance)
        tp_and_settle(rcon, ctrl, "world", 186.5, owY, -10.5, -50.0, -15.0, False)
        shot_before = ctrl.call({"op": "screenshot", "path": str(out_dir / "04_before_pillar_fixed.png"), "yaw": -50.0, "pitch": -15.0})
        rec = ClipRecorder(out_dir / "04_pillar_build_and_move.mp4")
        rec.start()
        ctrl.call({"op": "motion", "durationMs": 900, "startYaw": -50.0, "endYaw": -50.0, "startPitch": -15.0, "endPitch": -15.0})
        # Build 3-wide pillar in front of the border (x=199, z=-1..1) from ground level so viewer watches it rise without the wall moving!
        for h in [8, 16, 22, 28]:
            for pz in [-1, 0, 1]:
                rcon.cmd(f"wb pillar 199 {pz} {h}")
            ctrl.call({"op": "motion", "durationMs": 550, "startYaw": -50.0, "endYaw": -50.0, "startPitch": -15.0, "endPitch": -15.0})
        shot_ground = ctrl.call({"op": "screenshot", "path": str(out_dir / "04_pillar_from_ground.png"), "yaw": -50.0, "pitch": -15.0})
        # Then stand on top of the 22- and 28-block pillars looking down/along the wall (proves no floating band either)
        tp_and_settle(rcon, ctrl, "world", 199.5, owY + 22, 0.5, -35.0, 2.0, False)
        ctrl.call({"op": "motion", "durationMs": 1200, "startYaw": -35.0, "endYaw": -145.0, "startPitch": 2.0, "endPitch": -10.0})
        shot_top = ctrl.call({"op": "screenshot", "path": str(out_dir / "04_pillar_h22_standing.png"), "yaw": -15.0, "pitch": -6.0})
        tp_and_settle(rcon, ctrl, "world", 199.5, owY + 28, 0.5, -35.0, 2.0, False)
        ctrl.call({"op": "motion", "durationMs": 1200, "startYaw": -35.0, "endYaw": -145.0, "startPitch": 2.0, "endPitch": -10.0})
        shot_h28 = ctrl.call({"op": "screenshot", "path": str(out_dir / "04_pillar_h28_standing.png"), "yaw": -15.0, "pitch": -6.0})
        sheet = rec.stop()
        for pz in [-1, 0, 1]:
            rcon.cmd(f"wb pillar 199 {pz} 0")
        results["04_pillar_build_and_move"] = {"mp4": str(rec.out_mp4), "sheet": str(sheet), "before": shot_before["path"], "top": shot_top["path"], "h28": shot_h28["path"], "ground": shot_ground["path"]}

    # 5. Survival pushback (walk + sprint + diagonal into border)
    if want("05_walk_pushback"):
        log("Scenario 05: Survival walk/sprint/diagonal pushback ...")
        rcon.cmd("wb shape square")
        rcon.cmd("wb bypass false")
        rcon.cmd("wb gamemode survival")
        rcon.cmd("wb reset_pushes")
        rcon.cmd("wb on")
        tp_and_settle(rcon, ctrl, "world", 195.5, owY, 0.5, -90.0, 5.0, False)
        rec = ClipRecorder(out_dir / "05_walk_pushback.mp4")
        rec.start()
        # Walk straight into border (east wall at x=200.5)
        m1 = ctrl.call({"op": "motion", "durationMs": 2500, "startYaw": -90.0, "endYaw": -90.0, "startPitch": 5.0, "endPitch": 5.0, "forward": True, "telemetry": True})
        # Sprint straight into border
        m2 = ctrl.call({"op": "motion", "durationMs": 2200, "startYaw": -90.0, "endYaw": -90.0, "startPitch": 5.0, "endPitch": 5.0, "forward": True, "sprint": True, "telemetry": True})
        # Diagonal walk into border
        m3 = ctrl.call({"op": "motion", "durationMs": 2200, "startYaw": -50.0, "endYaw": -50.0, "startPitch": 5.0, "endPitch": 5.0, "forward": True, "telemetry": True})
        sheet = rec.stop()
        st = rcon.cmd("wb status")
        results["05_walk_pushback"] = {
            "mp4": str(rec.out_mp4), "sheet": str(sheet), "server_status": st.strip(),
            "walk_samples": m1.get("samples", []), "sprint_samples": m2.get("samples", []), "diag_samples": m3.get("samples", []),
        }

    # 6. Elytra double-space hop on ground (must NOT shoot border into sky!)
    if want("06_elytra_ground_hop"):
        log("Scenario 06: Elytra double-space hop on ground ...")
        rcon.cmd("wb shape square")
        rcon.cmd("wb bypass false")
        eq_out = rcon.cmd("wb equip_elytra")
        log(f"equip_elytra: {eq_out.strip()}")
        rcon.cmd("item replace entity WbTester armor.chest with minecraft:elytra")
        rcon.cmd("wb on")
        tp_and_settle(rcon, ctrl, "world", 190.5, owY, 0.5, -90.0, -18.0, False)
        rec = ClipRecorder(out_dir / "06_elytra_ground_hop.mp4")
        rec.start()
        # Phase A: Ground double-space hop (must glide briefly AND keep border grounded!)
        m0 = ctrl.call({"op": "motion", "durationMs": 500, "startYaw": -90.0, "endYaw": -90.0, "startPitch": -18.0, "endPitch": -18.0, "telemetry": True})
        m1 = ctrl.call({"op": "motion", "durationMs": 1500, "startYaw": -90.0, "endYaw": -90.0, "startPitch": -18.0, "endPitch": -18.0, "doubleTapJump": True, "secondTapHoldMs": 180, "telemetry": True})
        m2 = ctrl.call({"op": "motion", "durationMs": 1500, "startYaw": -90.0, "endYaw": -90.0, "startPitch": -18.0, "endPitch": -18.0, "doubleTapJump": True, "secondTapHoldMs": 180, "telemetry": True})
        hop_samples = m0.get("samples", []) + m1.get("samples", []) + m2.get("samples", [])
        # Phase B: Real Elytra flight from 8-block height (must stretch border smoothly toward sky!)
        rcon.cmd("wb pillar 184 0 8")
        tp_and_settle(rcon, ctrl, "world", 184.5, owY + 8, 0.5, -90.0, -5.0, False)
        m3 = ctrl.call({"op": "motion", "durationMs": 2200, "startYaw": -90.0, "endYaw": -90.0, "startPitch": -5.0, "endPitch": -12.0, "forward": True, "doubleTapJump": True, "secondTapHoldMs": 200, "telemetry": True})
        rcon.cmd("wb pillar 184 0 0")
        sheet = rec.stop()
        flight_samples = m3.get("samples", [])
        glided = any(s.get("gliding") for s in hop_samples)
        max_scale_y = max((s.get("maxDisplayScaleY", 0.0) for s in hop_samples), default=0.0)
        flight_glided = any(s.get("gliding") for s in flight_samples)
        flight_max_scale_y = max((s.get("maxDisplayScaleY", 0.0) for s in flight_samples), default=0.0)
        results["06_elytra_ground_hop"] = {
            "mp4": str(rec.out_mp4), "sheet": str(sheet),
            "glided_observed": glided, "maxDisplayScaleY": max_scale_y,
            "real_flight_glided": flight_glided, "real_flight_maxDisplayScaleY": flight_max_scale_y,
            "samples": hop_samples, "flight_samples": flight_samples,
        }

    # 7. Concentric region expansion (departure -> foothold, like Nordtal spawn milestones!)
    if want("07_region_expand_concentric"):
        log("Scenario 07: Concentric region expansion (departure -> foothold) ...")
        rcon.cmd("wb bypass true")
        rcon.cmd("wb gamemode creative")
        rcon.cmd("wb speed 1.5")
        rcon.cmd("wb shape regions_concentric")
        rcon.cmd("wb on")
        tp_and_settle(rcon, ctrl, "world", 188.5, owY + 2, -3.5, -125.0, 6.0, True)
        rec = ClipRecorder(out_dir / "07_region_expand_concentric.mp4")
        rec.start()
        ctrl.call({"op": "motion", "durationMs": 500, "startYaw": -125.0, "endYaw": -125.0, "startPitch": 6.0, "endPitch": 6.0})
        rcon.cmd("wb open foothold")
        m = ctrl.call({"op": "motion", "durationMs": 5500, "startYaw": -125.0, "endYaw": -115.0, "startPitch": 6.0, "endPitch": 8.0, "telemetry": True})
        sheet = rec.stop()
        results["07_region_expand_concentric"] = {"mp4": str(rec.out_mp4), "sheet": str(sheet), "samples": m.get("samples", [])}

    # 8. Adjacent polygon region expansion (base -> diagonal east wing)
    if want("08_region_expand_adjacent"):
        log("Scenario 08: Adjacent polygon region expansion ...")
        rcon.cmd("wb bypass true")
        rcon.cmd("wb gamemode creative")
        rcon.cmd("wb speed 2.0")
        rcon.cmd("wb shape regions_adjacent")
        rcon.cmd("wb on")
        tp_and_settle(rcon, ctrl, "world", 186.5, owY + 3, 0.5, -90.0, 8.0, True)
        rec = ClipRecorder(out_dir / "08_region_expand_adjacent.mp4")
        rec.start()
        ctrl.call({"op": "motion", "durationMs": 400, "startYaw": -90.0, "endYaw": -90.0, "startPitch": 8.0, "endPitch": 8.0})
        rcon.cmd("wb open east")
        m = ctrl.call({"op": "motion", "durationMs": 4800, "startYaw": -90.0, "endYaw": -75.0, "startPitch": 8.0, "endPitch": 10.0, "telemetry": True})
        sheet = rec.stop()
        results["08_region_expand_adjacent"] = {"mp4": str(rec.out_mp4), "sheet": str(sheet), "samples": m.get("samples", [])}

    # 9. Nether & End (near and far views of ledges/chasm/lava and island/void)
    if want("09_nether_and_end"):
        log("Scenario 09: Nether & End (near + far, ledges/chasm/void) ...")
        rcon.cmd("wb bypass true")
        rcon.cmd("wb gamemode creative")
        rcon.cmd("wb shape square")
        rcon.cmd("wb on")
        tp_and_settle(rcon, ctrl, "world_nether", 191.5, nY, 1.5, -125.0, 10.0, False)
        rec_n = ClipRecorder(out_dir / "09a_nether_near_far.mp4")
        rec_n.start()
        ctrl.call({"op": "motion", "durationMs": 2600, "startYaw": -135.0, "endYaw": -55.0, "startPitch": 10.0, "endPitch": 4.0})
        tp_and_settle(rcon, ctrl, "world_nether", 156.5, nY, 1.5, -110.0, 6.0, False)
        ctrl.call({"op": "motion", "durationMs": 2600, "startYaw": -115.0, "endYaw": -65.0, "startPitch": 6.0, "endPitch": 4.0})
        sheet_n = rec_n.stop()
        shot_n = ctrl.call({"op": "screenshot", "path": str(out_dir / "09a_nether_far.png"), "yaw": -90.0, "pitch": 5.0})

        tp_and_settle(rcon, ctrl, "world_the_end", 191.5, eY, 0.5, -125.0, 4.0, False)
        rec_e = ClipRecorder(out_dir / "09b_end_near_far.mp4")
        rec_e.start()
        ctrl.call({"op": "motion", "durationMs": 2600, "startYaw": -135.0, "endYaw": -55.0, "startPitch": 4.0, "endPitch": 0.0})
        tp_and_settle(rcon, ctrl, "world_the_end", 156.5, eY, 0.5, -110.0, 4.0, False)
        ctrl.call({"op": "motion", "durationMs": 2600, "startYaw": -115.0, "endYaw": -65.0, "startPitch": 4.0, "endPitch": 2.0})
        sheet_e = rec_e.stop()
        shot_e = ctrl.call({"op": "screenshot", "path": str(out_dir / "09b_end_far.png"), "yaw": -90.0, "pitch": 2.0})
        results["09_nether_and_end"] = {
            "nether_mp4": str(rec_n.out_mp4), "nether_sheet": str(sheet_n), "nether_far": shot_n["path"],
            "end_mp4": str(rec_e.out_mp4), "end_sheet": str(sheet_e), "end_far": shot_e["path"],
        }

    # 10. Grounded near-to-far & LOD showcase (long 400-block wall showing every LOD band from 3m to 120m!)
    if want("10_distance_lod_grounded"):
        log("Scenario 10: Grounded near-to-far & LOD sweep (3m -> 120m) ...")
        rcon.cmd("wb bypass true")
        rcon.cmd("wb gamemode creative")
        rcon.cmd("wb shape square")
        rcon.cmd("wb on")
        rcon.cmd("wb pillar 194 0 10")
        rcon.cmd("wb pillar 165 0 14")
        rcon.cmd("wb pillar 130 0 19")
        rec = ClipRecorder(out_dir / "10_distance_lod_grounded.mp4")
        tp_and_settle(rcon, ctrl, "world", 194.5, owY + 10, 0.5, -20.0, 4.0, False)
        rec.start()
        ctrl.call({"op": "motion", "durationMs": 3200, "startYaw": -20.0, "endYaw": -160.0, "startPitch": 4.0, "endPitch": 4.0})
        tp_and_settle(rcon, ctrl, "world", 165.5, owY + 14, 0.5, -45.0, 6.0, False)
        ctrl.call({"op": "motion", "durationMs": 3200, "startYaw": -45.0, "endYaw": -135.0, "startPitch": 6.0, "endPitch": 6.0})
        tp_and_settle(rcon, ctrl, "world", 130.5, owY + 19, 0.5, -50.0, 8.0, False)
        ctrl.call({"op": "motion", "durationMs": 3200, "startYaw": -50.0, "endYaw": -130.0, "startPitch": 8.0, "endPitch": 8.0})
        sheet = rec.stop()
        for px in (194, 165, 130):
            rcon.cmd(f"wb pillar {px} 0 0")
        results["10_distance_lod_grounded"] = {"mp4": str(rec.out_mp4), "sheet": str(sheet)}

    # 10b. Smooth continuous flight pullback (3m -> 115m) above treetops showing continuous LOD transitions in motion!
    if want("10b_distance_lod_flight"):
        log("Scenario 10b: Continuous flight pullback LOD sweep (3m -> 115m) ...")
        rcon.cmd("wb bypass true")
        rcon.cmd("wb gamemode creative")
        rcon.cmd("wb shape square")
        rcon.cmd("wb on")
        tp_and_settle(rcon, ctrl, "world", 197.5, owY + 22, 0.5, -80.0, 12.0, True)
        rec = ClipRecorder(out_dir / "10b_distance_lod_flight.mp4")
        rec.start()
        ctrl.call({"op": "motion", "durationMs": 3500, "startYaw": -80.0, "endYaw": -65.0, "startPitch": 12.0, "endPitch": 11.0, "back": True})
        ctrl.call({"op": "motion", "durationMs": 4500, "startYaw": -65.0, "endYaw": -115.0, "startPitch": 11.0, "endPitch": 10.0, "back": True})
        ctrl.call({"op": "motion", "durationMs": 2200, "startYaw": -115.0, "endYaw": -65.0, "startPitch": 10.0, "endPitch": 10.0})
        sheet = rec.stop()
        results["10b_distance_lod_flight"] = {"mp4": str(rec.out_mp4), "sheet": str(sheet)}

    # 11. Standing high on a hill overlooking meadow and valley (>22 blocks above meadow)
    if want("11_high_hill_overlook"):
        log("Scenario 11: Standing high on hill overlooking meadow & valley ...")
        rcon.cmd("wb bypass true")
        rcon.cmd("wb gamemode creative")
        rcon.cmd("wb shape square")
        rcon.cmd("wb on")
        # High hilltop at x=188.5, z=-38.5 sits 25 blocks above the meadow to inspect high-overlook terrain anchoring.
        tp_and_settle(rcon, ctrl, "world", 188.5, owY + 25, -38.5, -25.0, 14.0, False)
        rec = ClipRecorder(out_dir / "11_high_hill_overlook.mp4")
        rec.start()
        # Pan from south-east along wall over hill edge, meadow and valley, to east straight at ridge
        ctrl.call({"op": "motion", "durationMs": 3600, "startYaw": -15.0, "endYaw": -115.0, "startPitch": 18.0, "endPitch": 6.0})
        # Step to the forward crest closer to the border wall (x=194.5, z=-34.5) and look down the hill edge
        tp_and_settle(rcon, ctrl, "world", 194.5, owY + 22, -34.5, -18.0, 16.0, False)
        ctrl.call({"op": "motion", "durationMs": 3200, "startYaw": -12.0, "endYaw": -85.0, "startPitch": 18.0, "endPitch": 8.0})
        sheet = rec.stop()
        results["11_high_hill_overlook"] = {"mp4": str(rec.out_mp4), "sheet": str(sheet)}

    # 12. Hill edge (near slope walk + side overview across hill-to-meadow slope)
    if want("12_hill_edge"):
        log("Scenario 12: Hill edge slope continuity (near + side overview) ...")
        rcon.cmd("wb bypass true")
        rcon.cmd("wb gamemode creative")
        rcon.cmd("wb shape square")
        rcon.cmd("wb on")
        # Near view standing on the slope right beside the wall (x=195.5, z=-25.5)
        tp_and_settle(rcon, ctrl, "world", 195.5, owY + 11, -25.5, -25.0, 10.0, False)
        rec = ClipRecorder(out_dir / "12_hill_edge.mp4")
        rec.start()
        ctrl.call({"op": "motion", "durationMs": 2800, "startYaw": -15.0, "endYaw": -150.0, "startPitch": 10.0, "endPitch": -2.0})
        # Side overview from meadow (x=176.5, z=-10.5) showing the full slope climbing up the hill
        tp_and_settle(rcon, ctrl, "world", 176.5, owY + 2, -10.5, -145.0, -8.0, False)
        ctrl.call({"op": "motion", "durationMs": 3000, "startYaw": -155.0, "endYaw": -95.0, "startPitch": -10.0, "endPitch": 0.0})
        sheet = rec.stop()
        results["12_hill_edge"] = {"mp4": str(rec.out_mp4), "sheet": str(sheet)}

    # 13. Valley (from rim looking across deep valley dip + from inside valley floor)
    if want("13_valley"):
        log("Scenario 13: Valley dip & climb (rim + valley floor) ...")
        rcon.cmd("wb bypass true")
        rcon.cmd("wb gamemode creative")
        rcon.cmd("wb shape square")
        rcon.cmd("wb on")
        # Rim overlooking the valley (x=191.5, z=25.5, looking south-east across z=27..86)
        tp_and_settle(rcon, ctrl, "world", 191.5, owY + 1, 25.5, -22.0, 10.0, False)
        rec = ClipRecorder(out_dir / "13_valley.mp4")
        rec.start()
        ctrl.call({"op": "motion", "durationMs": 3000, "startYaw": -15.0, "endYaw": -65.0, "startPitch": 12.0, "endPitch": 6.0})
        # Down inside the valley floor (x=191.5, owY-14, z=52.5) looking north and south along both slopes
        tp_and_settle(rcon, ctrl, "world", 191.5, owY - 14, 52.5, -145.0, -6.0, False)
        ctrl.call({"op": "motion", "durationMs": 3200, "startYaw": -155.0, "endYaw": -25.0, "startPitch": -6.0, "endPitch": -6.0})
        sheet = rec.stop()
        results["13_valley"] = {"mp4": str(rec.out_mp4), "sheet": str(sheet)}

    # 14. Walk along & across detail-level distances (2m -> 10m -> 35m -> 60m -> 95m -> back to 2.5m)
    if want("14_detail_distance_walk"):
        log("Scenario 14: Walk along wall across detail-level distances (2m -> 95m) ...")
        rcon.cmd("wb bypass true")
        rcon.cmd("wb gamemode creative")
        rcon.cmd("wb shape square")
        rcon.cmd("wb on")
        # Start very close (2.5m from wall at x=198.0) to inspect close block-grid fade-in
        tp_and_settle(rcon, ctrl, "world", 198.0, owY, -4.5, -70.0, 2.0, False)
        rec = ClipRecorder(out_dir / "14_detail_distance_walk.mp4")
        rec.start()
        # Walk along the wall up close (2.5m) then back smoothly to ~10m
        ctrl.call({"op": "motion", "durationMs": 1800, "startYaw": -70.0, "endYaw": -90.0, "startPitch": 2.0, "endPitch": 2.0, "right": True})
        ctrl.call({"op": "motion", "durationMs": 2200, "startYaw": -90.0, "endYaw": -80.0, "startPitch": 2.0, "endPitch": 2.0, "back": True})
        # Medium distance (~34m, across 32m quantize boundary) walking parallel
        tp_and_settle(rcon, ctrl, "world", 166.5, owY, -4.5, -75.0, 2.0, False)
        ctrl.call({"op": "motion", "durationMs": 2400, "startYaw": -75.0, "endYaw": -105.0, "startPitch": 2.0, "endPitch": 2.0, "right": True})
        # Far-mid distance (~52m, across 48m particle boundary)
        tp_and_settle(rcon, ctrl, "world", 148.5, owY, -4.5, -75.0, 2.0, False)
        ctrl.call({"op": "motion", "durationMs": 2200, "startYaw": -75.0, "endYaw": -105.0, "startPitch": 2.0, "endPitch": 2.0, "right": True})
        # Far distance (~85m, testing far visibility and horizon fade)
        tp_and_settle(rcon, ctrl, "world", 115.5, owY, -2.5, -75.0, 2.0, False)
        ctrl.call({"op": "motion", "durationMs": 2400, "startYaw": -75.0, "endYaw": -105.0, "startPitch": 2.0, "endPitch": 2.0})
        sheet = rec.stop()
        results["14_detail_distance_walk"] = {"mp4": str(rec.out_mp4), "sheet": str(sheet)}

    return results


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--worktree", type=Path, default=HARNESS_DIR.parents[1])
    ap.add_argument("--out", type=Path, required=True)
    ap.add_argument("--profile", default="vanilla_1080p_oit_off", help="Single profile or comma-separated profiles")
    ap.add_argument("--scenarios", default="all", help="Comma-separated scenario names or 'all'")
    args = ap.parse_args()

    profiles = [p.strip() for p in args.profile.split(",") if p.strip()]
    for p in profiles:
        if p not in PROFILES:
            raise SystemExit(f"Unknown profile {p!r}; choose from {list(PROFILES.keys())}")

    args.out.mkdir(parents=True, exist_ok=True)
    run_root = HARNESS_DIR / "run"
    run_root.mkdir(parents=True, exist_ok=True)

    smp_jar, pack_zip = find_artifacts(args.worktree)
    log(f"Artifacts: smp={smp_jar.name}, pack={pack_zip.name}")
    xorg_proc, gpu = ensure_xorg(run_root / "logs")
    server_port = pick_free_port()
    rcon_port = pick_free_port()
    rcon_pass = secrets.token_urlsafe(24)
    paper_proc = None
    rcon = None
    try:
        paper_proc, rcon, coords = start_paper(smp_jar, run_root, server_port, rcon_port, rcon_pass)
        selected = [s.strip() for s in args.scenarios.split(",") if s.strip()]
        all_summaries = {}
        for profile in profiles:
            prof_out = args.out / profile if len(profiles) > 1 else args.out
            prof_out.mkdir(parents=True, exist_ok=True)
            client_proc = ctrl = None
            try:
                control_port = pick_free_port()
                client_proc, ctrl, status = start_client(profile, pack_zip, run_root, server_port, control_port)
                res = run_scenarios(rcon, ctrl, coords, prof_out, selected)
                summary = {"profile": profile, "gpu": gpu, "client_status": status, "scenarios": res}
                (prof_out / "summary.json").write_text(json.dumps(summary, indent=2), encoding="utf-8")
                all_summaries[profile] = summary
                log(f"Profile {profile} done! Summary written to {prof_out / 'summary.json'}")
            finally:
                if client_proc and ctrl:
                    try:
                        ctrl.call({"op": "quit"})
                    except Exception:
                        pass
                    ctrl.close()
                    stop_process(client_proc)
        if len(profiles) > 1:
            (args.out / "summary.json").write_text(json.dumps(all_summaries, indent=2), encoding="utf-8")
    finally:
        if paper_proc and rcon:
            try:
                rcon.cmd("stop")
            except Exception:
                pass
            rcon.close()
            stop_process(paper_proc)
        if xorg_proc:
            stop_process(xorg_proc)


if __name__ == "__main__":
    main()
