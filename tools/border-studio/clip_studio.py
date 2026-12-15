#!/usr/bin/env python3
"""
Nordtal World Border Test Stack & Clip Studio on worker host (RX 5700 XT, Xorg :99).
Runs an isolated Paper + Fabric 26.3 client, drives real gameplay scenarios,
records H.264 MP4 clips + keyframe contact sheets + telemetry JSON.
"""

import argparse
import glob
import json
import os
import secrets
import shutil
import socket
import struct
import subprocess
import tempfile
import time
from dataclasses import dataclass
from pathlib import Path

import provenance
from scenarios import SCENARIOS, Run

HARNESS_DIR = Path(__file__).resolve().parent
BASE_CACHE = Path(os.environ.get("BORDER_STUDIO_CACHE", str(HARNESS_DIR / "cache"))).resolve()
MODS_DIR = BASE_CACHE / "mods"
SHADERS_DIR = BASE_CACHE / "shaderpacks"
SERVER_DIR = BASE_CACHE / "server"
WORLD_CACHE_DIR = BASE_CACHE / "world-cache"
RUN_PARENT = HARNESS_DIR / "run"

GRADLE_CACHE = Path(os.environ.get("GRADLE_USER_HOME", str(Path.home() / ".gradle"))) / "caches"
MC_INFO_JSON = GRADLE_CACHE / "fabric-loom" / "26.3" / "mojang_minecraft_info.json"
MC_CLIENT_JAR = GRADLE_CACHE / "fabric-loom" / "26.3" / "minecraft-client.jar"
MC_ASSETS_DIR = GRADLE_CACHE / "fabric-loom" / "assets"

DISPLAY = os.environ.get("DISPLAY", ":99")

COMPLEMENTARY_ZIP = "ComplementaryUnbound_r5.10.zip"
MELLOW_ZIP = "Mellow v3.5.zip"
SODIUM_JAR = "sodium-fabric-0.9.2+mc26.3.jar"
IRIS_JAR = "iris-fabric-1.11.7+mc26.3.jar"
PACKETEVENTS_JAR = "packetevents-spigot-2.14.0.jar"

PROFILES = {
    "vanilla_1080p_oit_off": {"width": 1920, "height": 1080, "sodium_iris": False, "shader": None, "oit": False},
    "vanilla_1080p_oit_on": {"width": 1920, "height": 1080, "sodium_iris": False, "shader": None, "oit": True},
    "sodium_iris_1080p_off": {"width": 1920, "height": 1080, "sodium_iris": True, "shader": None, "oit": False},
    "mellow_1080p": {"width": 1920, "height": 1080, "sodium_iris": True, "shader": MELLOW_ZIP, "oit": False},
    "complementary_1080p": {"width": 1920, "height": 1080, "sodium_iris": True, "shader": COMPLEMENTARY_ZIP, "oit": False},
}


@dataclass(frozen=True)
class Artifacts:
    """The files a recording runs, all resolved to absolute paths."""

    smp_jar: Path
    pack_zip: Path
    plugin_jar: Path
    client_jar: Path
    paper_jar: Path
    paper_version: str
    paper_build: int

    def hashes(self) -> dict:
        files = {
            "smp_jar": self.smp_jar,
            "resource_pack": self.pack_zip,
            "wb_driver_plugin": self.plugin_jar,
            "wb_client_mod": self.client_jar,
            "paper": self.paper_jar,
            "shader_mellow": SHADERS_DIR / MELLOW_ZIP,
            "shader_complementary": SHADERS_DIR / COMPLEMENTARY_ZIP,
        }
        return {key: {"file": path.name, "sha256": provenance.sha256_file(path)} for key, path in files.items()}


def pick_free_port() -> int:
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as s:
        s.bind(("127.0.0.1", 0))
        return int(s.getsockname()[1])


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
    xorg_conf = logs_dir / "xorg-auto.conf"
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
        """Runs a command and raises when the driver reports an error or does not know the command."""
        self._send(2, command)
        _, _, resp = self._recv()
        if command.startswith("wb ") and (resp.startswith("wb error") or "Unknown or incomplete" in resp):
            raise RuntimeError(f"{command!r} failed: {resp.strip()}")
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
        for name in ("rfile", "sock"):
            handle = getattr(self, name)
            if handle is not None:
                try:
                    handle.close()
                except Exception:
                    pass
                setattr(self, name, None)


def make_contact_sheet(mp4: Path, cols: int, rows: int) -> Path | None:
    """Tiles evenly spaced frames of the clip into one PNG, or returns None when ffprobe or ffmpeg fails."""
    sheet_png = mp4.with_suffix(".sheet.png")
    sheet_png.unlink(missing_ok=True)
    n_frames = cols * rows
    probe = subprocess.run(
        ["ffprobe", "-v", "error", "-show_entries", "format=duration", "-of", "csv=p=0", str(mp4)],
        capture_output=True, text=True, check=False,
    )
    try:
        duration = float(probe.stdout.strip())
    except ValueError:
        duration = 0.0
    if probe.returncode != 0 or duration <= 0.0:
        log(f"No contact sheet for {mp4.name}: ffprobe rc={probe.returncode} {probe.stderr.strip()}")
        return None
    sample_fps = max(0.1, n_frames / max(duration, 0.5))
    tile = subprocess.run(
        [
            "ffmpeg", "-y", "-loglevel", "error",
            "-i", str(mp4),
            "-vf", f"fps={sample_fps:.4f},scale=426:240,tile={cols}x{rows}",
            "-frames:v", "1",
            str(sheet_png),
        ],
        capture_output=True, text=True, check=False,
    )
    if tile.returncode != 0 or not sheet_png.is_file() or sheet_png.stat().st_size == 0:
        log(f"No contact sheet for {mp4.name}: ffmpeg rc={tile.returncode} {tile.stderr.strip()}")
        return None
    return sheet_png


class ClipRecorder:
    """Records Minecraft's framebuffer via WbClientController into MP4 and a 3x2 contact sheet."""

    def __init__(self, out_mp4: Path, ctrl: ClientControl, fps: int = 25):
        self.out_mp4 = out_mp4
        self.fps = fps
        self.ctrl = ctrl

    def start(self) -> None:
        self.out_mp4.parent.mkdir(parents=True, exist_ok=True)
        self.out_mp4.unlink(missing_ok=True)
        self.ctrl.call({"op": "record_start", "path": str(self.out_mp4), "fps": self.fps})
        time.sleep(0.1)

    def stop(self, sheet_cols: int = 3, sheet_rows: int = 2) -> Path | None:
        """Finalizes the clip, raises unless it holds frames, and returns the contact sheet when one was made."""
        resp = self.ctrl.call({"op": "record_stop"})
        if int(resp.get("frames", 0)) <= 0 or not self.out_mp4.is_file() or self.out_mp4.stat().st_size == 0:
            raise RuntimeError(f"Recording {self.out_mp4} produced no usable clip: {resp}")
        return make_contact_sheet(self.out_mp4, sheet_cols, sheet_rows)


def find_artifacts(worktree: Path) -> tuple[Path, Path]:
    """Returns the SMP jar and the pack zip of the version the worktree builds, never another version's leftovers."""
    version = provenance.project_version(worktree)
    smp_jar = worktree / "smp/build/libs" / f"smp-{version}.jar"
    pack_zip = worktree / "resource-pack/build/distributions" / f"nordtal-resource-pack-{version}.zip"
    missing = [str(p) for p in (smp_jar, pack_zip) if not p.is_file()]
    if missing:
        raise FileNotFoundError(f"Missing build artifacts of version {version}: {missing}")
    return smp_jar.resolve(), pack_zip.resolve()


def resolve_artifacts(worktree: Path) -> Artifacts:
    smp_jar, pack_zip = find_artifacts(worktree)
    harness = worktree / "tools" / "border-studio"
    plugin_jar = harness / "server-plugin" / "wb-driver-plugin.jar"
    client_jar = harness / "client-mod" / "wb-client-mod.jar"
    version, build = provenance.paper_pin(worktree)
    paper_jar = provenance.ensure_paper(SERVER_DIR, version, build)
    required = [plugin_jar, client_jar, SERVER_DIR / PACKETEVENTS_JAR, SHADERS_DIR / MELLOW_ZIP, SHADERS_DIR / COMPLEMENTARY_ZIP]
    missing = [str(p) for p in required if not p.is_file()]
    if missing:
        raise FileNotFoundError(f"Missing harness files: {missing}")
    return Artifacts(smp_jar, pack_zip, plugin_jar.resolve(), client_jar.resolve(), paper_jar.resolve(), version, build)


def stop_process(proc: subprocess.Popen) -> None:
    if proc.poll() is not None:
        return
    proc.terminate()
    try:
        proc.wait(timeout=10)
    except subprocess.TimeoutExpired:
        proc.kill()
        proc.wait(timeout=5)


def wait_for_driver(rcon: RconClient) -> None:
    for _ in range(30):
        try:
            if "wb borderEnabled=" in rcon.cmd("wb status"):
                return
        except RuntimeError:
            pass  # The command tree is not registered yet.
        time.sleep(0.4)
    raise RuntimeError("The wb driver did not answer 'wb status' within 12 s; its plugin did not load")


def prepare_world(rcon: RconClient) -> dict:
    """Builds the test terrain and returns the standing heights of the three dimensions."""
    prep = rcon.cmd("wb prep_world")
    log(f"prep_world: {prep.strip()}")
    if "wb prep_world ok" not in prep:
        raise RuntimeError(f"wb prep_world did not report ok: {prep.strip()!r}")
    coords = {}
    for tok in prep.split():
        key, _, value = tok.partition("=")
        if key in ("owY", "nY", "eY"):
            coords[key] = int(value)
    if len(coords) != 3:
        raise RuntimeError(f"wb prep_world did not report owY, nY and eY: {prep.strip()!r}")
    for world, radius in (("world", 8), ("world_nether", 6), ("world_the_end", 6)):
        reply = rcon.cmd(f"wb preload {world} 12 0 {radius}")
        if "wb preload ok" not in reply:
            raise RuntimeError(f"wb preload {world} did not report ok: {reply.strip()!r}")
    return coords


def write_server_files(srv_dir: Path, plugin_jar: Path, server_port: int, rcon_port: int, rcon_pass: str) -> None:
    plugins_dir = srv_dir / "plugins"
    plugins_dir.mkdir(parents=True, exist_ok=True)
    if WORLD_CACHE_DIR.exists():
        for wn in ["world", "world_nether", "world_the_end"]:
            src, dst = WORLD_CACHE_DIR / wn, srv_dir / wn
            if src.exists() and not dst.exists():
                shutil.copytree(src, dst)
    shutil.copy2(SERVER_DIR / PACKETEVENTS_JAR, plugins_dir / PACKETEVENTS_JAR)
    shutil.copy2(plugin_jar, plugins_dir / "wb-driver-plugin.jar")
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


def start_paper(
    artifacts: Artifacts, run_root: Path, server_port: int, rcon_port: int, rcon_pass: str
) -> tuple[subprocess.Popen, RconClient, dict]:
    srv_dir = run_root / "paper-run"
    write_server_files(srv_dir, artifacts.plugin_jar, server_port, rcon_port, rcon_pass)
    log_file = srv_dir / "server.log"
    cmd = ["java", "-Xms2G", "-Xmx2G", "-XX:+UseG1GC", f"-Dwb.smpJar={artifacts.smp_jar}",
           "-jar", str(artifacts.paper_jar), "--nogui"]
    log(f"Starting Paper {artifacts.paper_version} build {artifacts.paper_build} on 127.0.0.1:{server_port} (RCON :{rcon_port}) ...")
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
        wait_for_driver(rcon)
        return proc, rcon, prepare_world(rcon)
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


def write_client_files(run_dir: Path, prof: dict, artifacts: Artifacts, server_port: int) -> None:
    for d in ["mods", "resourcepacks", "shaderpacks", "config"]:
        (run_dir / d).mkdir(parents=True)
    shutil.copy2(artifacts.client_jar, run_dir / "mods" / "wb-client-mod.jar")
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
    shutil.copy2(artifacts.pack_zip, run_dir / "resourcepacks" / "nordtal-pack.zip")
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


def wait_in_world(ctrl: ClientControl, proc: subprocess.Popen, log_file: Path) -> dict:
    deadline = time.time() + 120.0
    while time.time() < deadline:
        if proc.poll() is not None:
            raise RuntimeError(f"Client exited early:\n{log_file.read_text(errors='replace')[-2500:]}")
        status = ctrl.call({"op": "status"})
        if status.get("inWorld"):
            return status
        time.sleep(0.4)
    raise TimeoutError("Client did not enter world")


def start_client(
    profile_name: str, artifacts: Artifacts, run_root: Path, server_port: int, control_port: int
) -> tuple[subprocess.Popen, ClientControl, dict]:
    prof = PROFILES[profile_name]
    run_dir = run_root / f"client-{profile_name}"
    write_client_files(run_dir, prof, artifacts, server_port)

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
        status = wait_in_world(ctrl, proc, log_file)
        ctrl.call({"op": "set_hud", "hidden": True})
        log(f"Client ready: {status.get('glRenderer')} {status.get('fbWidth')}x{status.get('fbHeight')} OIT={status.get('improvedTransparency')} shader={status.get('irisPackName')}")
        return proc, ctrl, status
    except Exception:
        ctrl.close()
        stop_process(proc)
        raise


def parse_selection(raw: str) -> list[str]:
    selected = [s.strip() for s in raw.split(",") if s.strip()]
    unknown = [s for s in selected if s != "all" and s not in SCENARIOS]
    if not selected or unknown:
        raise SystemExit(f"Unknown scenario(s) {unknown or raw!r}; choose 'all' or from {list(SCENARIOS)}")
    return selected


def run_scenarios(rcon: RconClient, ctrl: ClientControl, coords: dict, out_dir: Path, selected: list[str]) -> dict:
    run = Run(rcon, ctrl, coords, out_dir, ClipRecorder, log)
    return {name: fn(run) for name, fn in SCENARIOS.items() if "all" in selected or name in selected}


def copy_logs(run_root: Path, out_dir: Path) -> None:
    logs_out = out_dir / "logs"
    logs_out.mkdir(parents=True, exist_ok=True)
    for src in [run_root / "paper-run" / "server.log", run_root / "logs" / "xorg.log", *run_root.glob("client-*/client.log")]:
        if src.is_file():
            name = f"{src.parent.name}-{src.name}" if src.name == "client.log" else src.name
            shutil.copy2(src, logs_out / name)


def record_profile(profile: str, artifacts: Artifacts, run_root: Path, rcon: RconClient, coords: dict,
                   server_port: int, prof_out: Path, selected: list[str], gpu: str, prov: dict) -> dict:
    client_proc = ctrl = None
    try:
        client_proc, ctrl, status = start_client(profile, artifacts, run_root, server_port, pick_free_port())
        res = run_scenarios(rcon, ctrl, coords, prof_out, selected)
        summary = {"profile": profile, "gpu": gpu, "client_status": status, "provenance": prov, "scenarios": res}
        (prof_out / "summary.json").write_text(json.dumps(summary, indent=2), encoding="utf-8")
        log(f"Profile {profile} done! Summary written to {prof_out / 'summary.json'}")
        return summary
    finally:
        if client_proc and ctrl:
            try:
                ctrl.call({"op": "quit"})
            except Exception:
                pass
            ctrl.close()
            stop_process(client_proc)


def build_provenance(worktree: Path, allow_dirty: bool, artifacts: Artifacts, state: dict) -> dict:
    return {
        "worktree": str(worktree),
        "commit": state["commit"],
        "dirty": state["dirty"],
        "allowDirty": allow_dirty,
        "changes": state["changes"][:50],
        "paper": {"version": artifacts.paper_version, "build": artifacts.paper_build},
        "artifacts": artifacts.hashes(),
    }


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--worktree", type=Path, default=HARNESS_DIR.parents[1])
    ap.add_argument("--out", type=Path, required=True)
    ap.add_argument("--profile", default="vanilla_1080p_oit_off", help="Single profile or comma-separated profiles")
    ap.add_argument("--scenarios", default="all", help="Comma-separated scenario names or 'all'")
    ap.add_argument("--allow-dirty", action="store_true", help="Record from a worktree with uncommitted changes")
    args = ap.parse_args()

    profiles = [p.strip() for p in args.profile.split(",") if p.strip()]
    for p in profiles:
        if p not in PROFILES:
            raise SystemExit(f"Unknown profile {p!r}; choose from {list(PROFILES.keys())}")
    selected = parse_selection(args.scenarios)

    worktree = args.worktree.resolve()
    out_dir = args.out.resolve()
    state = provenance.worktree_state(worktree)
    provenance.require_clean(state, args.allow_dirty)
    log(f"Building {worktree} at {state['commit'][:12]}{' (dirty)' if state['dirty'] else ''} ...")
    provenance.build_worktree(worktree)
    artifacts = resolve_artifacts(worktree)
    prov = build_provenance(worktree, args.allow_dirty, artifacts, state)
    log(f"Artifacts: smp={artifacts.smp_jar.name}, pack={artifacts.pack_zip.name}, paper={artifacts.paper_jar.name}")

    out_dir.mkdir(parents=True, exist_ok=True)
    RUN_PARENT.mkdir(parents=True, exist_ok=True)
    run_root = Path(tempfile.mkdtemp(prefix=f"{time.strftime('%Y%m%d-%H%M%S')}-", dir=RUN_PARENT))
    xorg_proc = paper_proc = rcon = None
    try:
        xorg_proc, gpu = ensure_xorg(run_root / "logs")
        server_port, rcon_port, rcon_pass = pick_free_port(), pick_free_port(), secrets.token_urlsafe(24)
        paper_proc, rcon, coords = start_paper(artifacts, run_root, server_port, rcon_port, rcon_pass)
        all_summaries = {}
        for profile in profiles:
            prof_out = out_dir / profile if len(profiles) > 1 else out_dir
            prof_out.mkdir(parents=True, exist_ok=True)
            all_summaries[profile] = record_profile(
                profile, artifacts, run_root, rcon, coords, server_port, prof_out, selected, gpu, prov)
        if len(profiles) > 1:
            all_summaries["provenance"] = prov
            (out_dir / "summary.json").write_text(json.dumps(all_summaries, indent=2), encoding="utf-8")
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
        copy_logs(run_root, out_dir)
        shutil.rmtree(run_root, ignore_errors=True)


if __name__ == "__main__":
    main()
