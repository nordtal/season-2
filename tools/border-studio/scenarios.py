"""Scenarios of the border clip studio. Each one drives the server and the client and returns its summary entry."""

import math
import time
from pathlib import Path
from typing import Callable

WORLD_TO_DIM = {
    "world": "minecraft:overworld",
    "world_nether": "minecraft:the_nether",
    "world_the_end": "minecraft:the_end",
}

# Every clip that is not itself a distance sweep ends with a mid and a far look at its feature.
LOOK_STEPS = (("mid", 30.0), ("far", 75.0))
LOOK_HOLD_MS = 1500
EYE_HEIGHT = 1.62
HOVER_ABOVE_GROUND = 6.0
MAX_LOOK_PITCH = 45.0

SCENARIOS: dict[str, Callable[["Run"], dict]] = {}


def scenario(name: str):
    def register(fn: Callable[["Run"], dict]) -> Callable[["Run"], dict]:
        SCENARIOS[name] = fn
        return fn

    return register


def reply_fields(reply: str) -> dict:
    """Reads the key=value tokens of a driver reply."""
    return dict(tok.split("=", 1) for tok in reply.split() if "=" in tok)


class Run:
    """The server, the client and the output folder of one profile."""

    def __init__(self, rcon, ctrl, coords: dict, out_dir: Path, recorder_cls, log):
        self.rcon = rcon
        self.ctrl = ctrl
        self.owY, self.nY, self.eY = coords["owY"], coords["nY"], coords["eY"]
        self.out_dir = out_dir
        self.recorder_cls = recorder_cls
        self.log = log

    def cmds(self, *commands: str) -> None:
        for command in commands:
            self.rcon.cmd(command)

    def setup(self, shape: str) -> None:
        self.cmds("wb bypass true", "wb gamemode creative", f"wb shape {shape}", "wb on")

    def recorder(self, filename: str):
        return self.recorder_cls(self.out_dir / filename, self.ctrl)

    def finish(self, rec, **extra) -> dict:
        sheet = rec.stop()
        return {"mp4": str(rec.out_mp4), "sheet": str(sheet) if sheet else None, **extra}

    def motion(self, duration_ms: int, yaw: tuple[float, float] | None = None,
               pitch: tuple[float, float] | None = None, **flags) -> dict:
        req = {"op": "motion", "durationMs": duration_ms, **flags}
        if yaw is not None:
            req["startYaw"], req["endYaw"] = yaw
        if pitch is not None:
            req["startPitch"], req["endPitch"] = pitch
        return self.ctrl.call(req)

    def shot(self, filename: str, yaw: float, pitch: float) -> str:
        resp = self.ctrl.call({"op": "screenshot", "path": str(self.out_dir / filename), "yaw": yaw, "pitch": pitch})
        return resp["path"]

    def ground(self, x: float, z: float) -> int:
        """Returns the height at which a player stands on the overworld column."""
        return int(reply_fields(self.rcon.cmd(f"wb ground {x} {z}"))["y"])

    def tp(self, world: str, x: float, y: float, z: float, yaw: float, pitch: float, flying: bool = False) -> None:
        reply = self.rcon.cmd(f"wb tp {world} {x} {y} {z} {yaw} {pitch} {'true' if flying else 'false'}")
        if not reply.startswith("wb tp ok"):
            raise RuntimeError(f"Teleport to {world} ({x}, {y}, {z}) was not acknowledged: {reply.strip()}")
        expected_dim = WORLD_TO_DIM[world]
        deadline = time.monotonic() + 12.0
        while time.monotonic() < deadline:
            st = self.ctrl.call({"op": "status"})
            if st.get("world") == expected_dim and math.hypot(st.get("x", 0) - x, st.get("z", 0) - z) <= 2.5:
                break
            time.sleep(0.15)
        else:
            raise TimeoutError(f"Teleport to {world} ({x}, {y}, {z}) timed out")
        settled = self.ctrl.call({
            "op": "wait_chunks", "timeoutMs": 15000, "minFrames": 15, "minSettleMs": 450,
            "expectedWorld": expected_dim, "expectedX": x, "expectedY": y, "expectedZ": z,
            "yaw": yaw, "pitch": pitch, "expectedMinDisplays": 1,
        })
        if settled.get("timedOut"):
            raise TimeoutError(f"Chunk settle timed out at {world} ({x}, {y}, {z}): {settled}")

    def looks(self, world: str, feature: tuple[float, float], toward: tuple[float, float], aim_y: float,
              standing_y: float | None = None) -> list[dict]:
        """Stands inside the border at about 30 and 75 blocks from the feature and looks at it for a moment each.

        The standing point is the farthest one up to that distance on the ray from the feature toward `toward`,
        so a small border gives a shorter look. The overworld takes its height from the terrain and hovers above
        ground that is not prepared. The other dimensions pass the height of their bridge.
        """
        results = []
        for label, requested in LOOK_STEPS:
            found = reply_fields(self.rcon.cmd(
                f"wb stand {world} {feature[0]} {feature[1]} {toward[0]} {toward[1]} {requested}"))
            x, z = float(found["x"]), float(found["z"])
            flying = False
            if standing_y is None:
                y = float(found["y"])
                if found.get("prepared") != "true":
                    y, flying = y + HOVER_ABOVE_GROUND, True
            else:
                y = float(standing_y)
            yaw, pitch = aim_at(x, y, z, feature, aim_y)
            self.tp(world, x, y, z, yaw, pitch, flying)
            self.motion(LOOK_HOLD_MS, (yaw, yaw), (pitch, pitch))
            results.append({
                "label": label, "requestedBlocks": requested, "distance": float(found["d"]),
                "standing": [x, y, z], "yaw": yaw, "pitch": pitch, "hover": flying,
            })
        return results


def aim_at(x: float, y: float, z: float, feature: tuple[float, float], aim_y: float) -> tuple[float, float]:
    """Returns the yaw and pitch that turn a player at the point toward the feature at the given height."""
    dx, dz = feature[0] - x, feature[1] - z
    yaw = math.degrees(math.atan2(-dx, dz))
    pitch = math.degrees(math.atan2(y + EYE_HEIGHT - aim_y, math.hypot(dx, dz)))
    return round(yaw, 2), round(max(-MAX_LOOK_PITCH, min(MAX_LOOK_PITCH, pitch)), 2)


@scenario("01_square_corner_anim")
def square_corner(run: Run) -> dict:
    run.log("Scenario 01: Square corner & close-up animation ...")
    run.setup("corner_square")
    run.tp("world", 193.5, run.owY, 0.5, -135.0, 2.0)
    rec = run.recorder("01_square_corner_anim.mp4")
    rec.start()
    # Hold still facing the NE corner (200.5, -5.5) for 2 s to measure animation smoothness and twitching.
    run.motion(2000, (-135.0, -135.0), (2.0, 2.0))
    # Step right up to the 90 degree corner (stays inside) and inspect the mitered join.
    run.tp("world", 198.2, run.owY, -3.2, -135.0, 2.0)
    run.motion(1800, (-120.0, -150.0), (2.0, -6.0))
    looks = run.looks("world", (200.5, -5.5), (175.0, 19.0), run.owY + 3)
    entry = run.finish(rec, looks=looks)
    # The looks leave the player at the far viewpoint, so return to the corner before the closeup.
    run.tp("world", 198.2, run.owY, -3.2, -135.0, 0.0)
    entry["closeup"] = run.shot("01_square_corner_closeup.png", -135.0, 0.0)
    return entry


@scenario("02_polygon_l_concave")
def polygon_l(run: Run) -> dict:
    run.log("Scenario 02: L-polygon concave notch & corners ...")
    run.setup("polygon_l")
    # Stand inside the L looking at the 90 degree concave notch at (195.5, 0.5).
    run.tp("world", 191.5, run.owY, -3.5, -45.0, 2.0)
    rec = run.recorder("02_polygon_l_concave.mp4")
    rec.start()
    run.motion(2400, (-65.0, -25.0), (2.0, -5.0))
    run.tp("world", 193.5, run.owY, -1.5, -45.0, 2.0)
    run.motion(1600, (-35.0, -55.0), (2.0, 2.0))
    looks = run.looks("world", (195.5, 0.5), (150.0, -7.0), run.owY + 3)
    entry = run.finish(rec, looks=looks)
    # The looks leave the player at the far viewpoint, so return near the notch before the closeup.
    run.tp("world", 193.5, run.owY, -1.5, -45.0, 2.0)
    entry["closeup"] = run.shot("02_polygon_l_notch.png", -45.0, 2.0)
    return entry


@scenario("03_polygon_diag")
def polygon_diag(run: Run) -> dict:
    run.log("Scenario 03: Diagonal irregular polygon ...")
    run.setup("polygon_diag")
    run.tp("world", 188.5, run.owY, 2.5, -135.0, 2.0)
    rec = run.recorder("03_polygon_diag.mp4")
    rec.start()
    run.motion(3200, (-145.0, -45.0), (2.0, -4.0))
    run.motion(2000, (-45.0, -110.0), (-4.0, 2.0), forward=True)
    looks = run.looks("world", (204.0, -5.0), (170.0, 0.0), run.owY + 3)
    entry = run.finish(rec, looks=looks)
    # Move right inside the diagonal vertex at (204.5, -4.5) where two diagonal edges meet at an acute corner.
    run.tp("world", 200.5, run.owY, -4.5, -90.0, 2.0)
    entry["closeup"] = run.shot("03_polygon_diag_closeup.png", -90.0, 2.0)
    return entry


def build_pillars(run: Run, height: int) -> None:
    for pz in (-1, 0, 1):
        run.rcon.cmd(f"wb pillar 199 {pz} {height}")


@scenario("04_pillar_build_and_move")
def pillar_build(run: Run) -> dict:
    run.log("Scenario 04: Pillaring up right at border (x=199) & moving ...")
    run.setup("square")
    build_pillars(run, 0)
    ground_view = (186.5, run.owY, -10.5, -50.0, -15.0)
    # Record a fixed viewpoint before building the pillar to prove the wall does not move.
    run.tp("world", *ground_view)
    before = run.shot("04_before_pillar_fixed.png", -50.0, -15.0)
    rec = run.recorder("04_pillar_build_and_move.mp4")
    rec.start()
    run.motion(900, (-50.0, -50.0), (-15.0, -15.0))
    # Build a 3-wide pillar in front of the border from ground level so the viewer watches it rise.
    for height in (8, 16, 22):
        build_pillars(run, height)
        run.motion(550, (-50.0, -50.0), (-15.0, -15.0))
    # Stand on top of the 22-block pillar before the columns grow past it.
    run.tp("world", 199.5, run.owY + 22, 0.5, -35.0, 2.0)
    run.motion(1200, (-35.0, -145.0), (2.0, -10.0))
    top = run.shot("04_pillar_h22_standing.png", -15.0, -6.0)
    run.tp("world", *ground_view)
    build_pillars(run, 28)
    run.motion(550, (-50.0, -50.0), (-15.0, -15.0))
    from_ground = run.shot("04_pillar_from_ground.png", -50.0, -15.0)
    run.tp("world", 199.5, run.owY + 28, 0.5, -35.0, 2.0)
    run.motion(1200, (-35.0, -145.0), (2.0, -10.0))
    h28 = run.shot("04_pillar_h28_standing.png", -15.0, -6.0)
    looks = run.looks("world", (199.5, 0.5), (125.5, 0.5), run.owY + 14)
    build_pillars(run, 0)
    return run.finish(rec, before=before, top=top, h28=h28, ground=from_ground, looks=looks)


@scenario("05_walk_pushback")
def walk_pushback(run: Run) -> dict:
    run.log("Scenario 05: Survival walk/sprint/diagonal pushback ...")
    run.cmds("wb shape square", "wb bypass false", "wb gamemode survival", "wb reset_pushes", "wb on")
    run.tp("world", 195.5, run.owY, 0.5, -90.0, 5.0)
    rec = run.recorder("05_walk_pushback.mp4")
    rec.start()
    still = (-90.0, -90.0), (5.0, 5.0)
    # Walk straight into the east wall at x=200.5, then sprint into it, then walk diagonally into it.
    walk = run.motion(2500, *still, forward=True, telemetry=True)
    sprint = run.motion(2200, *still, forward=True, sprint=True, telemetry=True)
    diag = run.motion(2200, (-50.0, -50.0), (5.0, 5.0), forward=True, telemetry=True)
    looks = run.looks("world", (200.5, 0.5), (125.5, 0.5), run.owY + 3)
    status = run.rcon.cmd("wb status")
    return run.finish(
        rec, server_status=status.strip(), looks=looks,
        walk_samples=walk.get("samples", []), sprint_samples=sprint.get("samples", []),
        diag_samples=diag.get("samples", []))


@scenario("06_elytra_ground_hop")
def elytra_ground_hop(run: Run) -> dict:
    run.log("Scenario 06: Elytra double-space hop on ground ...")
    run.cmds("wb shape square", "wb bypass false")
    run.log(f"equip_elytra: {run.rcon.cmd('wb equip_elytra').strip()}")
    run.cmds("item replace entity WbTester armor.chest with minecraft:elytra", "wb on")
    run.tp("world", 190.5, run.owY, 0.5, -90.0, -18.0)
    rec = run.recorder("06_elytra_ground_hop.mp4")
    rec.start()
    flat = (-90.0, -90.0), (-18.0, -18.0)
    hop = dict(doubleTapJump=True, secondTapHoldMs=180, telemetry=True)
    # Phase A: ground double-space hop. The player must glide briefly and the border must stay grounded.
    hop_samples = []
    for duration, flags in ((500, {"telemetry": True}), (1500, hop), (1500, hop)):
        hop_samples += run.motion(duration, *flat, **flags).get("samples", [])
    # Phase B: real elytra flight from 8 blocks up. The border must stretch toward the sky smoothly.
    run.rcon.cmd("wb pillar 184 0 8")
    run.tp("world", 184.5, run.owY + 8, 0.5, -90.0, -5.0)
    flight = run.motion(2200, (-90.0, -90.0), (-5.0, -12.0), forward=True, doubleTapJump=True,
                        secondTapHoldMs=200, telemetry=True)
    run.rcon.cmd("wb pillar 184 0 0")
    looks = run.looks("world", (200.5, 0.5), (125.5, 0.5), run.owY + 3)
    flight_samples = flight.get("samples", [])
    return run.finish(
        rec, looks=looks,
        glided_observed=any(s.get("gliding") for s in hop_samples),
        maxDisplayScaleY=max((s.get("maxDisplayScaleY", 0.0) for s in hop_samples), default=0.0),
        real_flight_glided=any(s.get("gliding") for s in flight_samples),
        real_flight_maxDisplayScaleY=max((s.get("maxDisplayScaleY", 0.0) for s in flight_samples), default=0.0),
        samples=hop_samples, flight_samples=flight_samples)


@scenario("07_region_expand_concentric")
def region_expand_concentric(run: Run) -> dict:
    run.log("Scenario 07: Concentric region expansion (departure -> foothold) ...")
    run.cmds("wb bypass true", "wb gamemode creative", "wb speed 1.5", "wb shape regions_concentric", "wb on")
    run.tp("world", 188.5, run.owY + 2, -3.5, -125.0, 6.0, True)
    rec = run.recorder("07_region_expand_concentric.mp4")
    rec.start()
    run.motion(500, (-125.0, -125.0), (6.0, 6.0))
    run.rcon.cmd("wb open foothold")
    motion = run.motion(5500, (-125.0, -115.0), (6.0, 8.0), telemetry=True)
    # The looks stand inside the departure region, which is inside the border whether or not foothold is open yet.
    looks = run.looks("world", (210.5, 0.5), (175.5, 0.5), run.owY + 3)
    return run.finish(rec, looks=looks, samples=motion.get("samples", []))


@scenario("08_region_expand_adjacent")
def region_expand_adjacent(run: Run) -> dict:
    run.log("Scenario 08: Adjacent polygon region expansion ...")
    run.cmds("wb bypass true", "wb gamemode creative", "wb speed 2.0", "wb shape regions_adjacent", "wb on")
    run.tp("world", 186.5, run.owY + 3, 0.5, -90.0, 8.0, True)
    rec = run.recorder("08_region_expand_adjacent.mp4")
    rec.start()
    run.motion(400, (-90.0, -90.0), (8.0, 8.0))
    run.rcon.cmd("wb open east")
    motion = run.motion(4800, (-90.0, -75.0), (8.0, 10.0), telemetry=True)
    looks = run.looks("world", (208.0, 0.5), (166.5, 0.5), run.owY + 3)
    return run.finish(rec, looks=looks, samples=motion.get("samples", []))


@scenario("09_nether_and_end")
def nether_and_end(run: Run) -> dict:
    run.log("Scenario 09: Nether & End (near + far, ledges/chasm/void) ...")
    run.setup("square")
    run.tp("world_nether", 191.5, run.nY, 1.5, -125.0, 10.0)
    rec_n = run.recorder("09a_nether_near_far.mp4")
    rec_n.start()
    run.motion(2600, (-135.0, -55.0), (10.0, 4.0))
    run.tp("world_nether", 156.5, run.nY, 1.5, -110.0, 6.0)
    run.motion(2600, (-115.0, -65.0), (6.0, 4.0))
    nether_looks = run.looks("world_nether", (200.5, 0.5), (110.5, 0.5), run.nY + 3, standing_y=run.nY)
    nether = run.finish(rec_n, looks=nether_looks)
    nether_far = run.shot("09a_nether_far.png", -90.0, 5.0)

    run.tp("world_the_end", 191.5, run.eY, 0.5, -125.0, 4.0)
    rec_e = run.recorder("09b_end_near_far.mp4")
    rec_e.start()
    run.motion(2600, (-135.0, -55.0), (4.0, 0.0))
    run.tp("world_the_end", 156.5, run.eY, 0.5, -110.0, 4.0)
    run.motion(2600, (-115.0, -65.0), (4.0, 2.0))
    end_looks = run.looks("world_the_end", (200.5, 0.5), (110.5, 0.5), run.eY + 3, standing_y=run.eY)
    end = run.finish(rec_e, looks=end_looks)
    end_far = run.shot("09b_end_far.png", -90.0, 2.0)
    return {
        "nether_mp4": nether["mp4"], "nether_sheet": nether["sheet"], "nether_far": nether_far,
        "nether_looks": nether_looks,
        "end_mp4": end["mp4"], "end_sheet": end["sheet"], "end_far": end_far, "end_looks": end_looks,
    }


@scenario("10_distance_lod_grounded")
def distance_lod_grounded(run: Run) -> dict:
    run.log("Scenario 10: Grounded near-to-far & LOD sweep (3m -> 120m) ...")
    run.setup("square")
    run.cmds("wb pillar 194 0 10", "wb pillar 165 0 14", "wb pillar 130 0 19")
    rec = run.recorder("10_distance_lod_grounded.mp4")
    run.tp("world", 194.5, run.owY + 10, 0.5, -20.0, 4.0)
    rec.start()
    run.motion(3200, (-20.0, -160.0), (4.0, 4.0))
    run.tp("world", 165.5, run.owY + 14, 0.5, -45.0, 6.0)
    run.motion(3200, (-45.0, -135.0), (6.0, 6.0))
    run.tp("world", 130.5, run.owY + 19, 0.5, -50.0, 8.0)
    run.motion(3200, (-50.0, -130.0), (8.0, 8.0))
    entry = run.finish(rec)
    for px in (194, 165, 130):
        run.rcon.cmd(f"wb pillar {px} 0 0")
    return entry


@scenario("10b_distance_lod_flight")
def distance_lod_flight(run: Run) -> dict:
    run.log("Scenario 10b: Continuous flight pullback LOD sweep (3m -> 115m) ...")
    run.setup("square")
    run.tp("world", 197.5, run.owY + 22, 0.5, -80.0, 12.0, True)
    rec = run.recorder("10b_distance_lod_flight.mp4")
    rec.start()
    run.motion(3500, (-80.0, -65.0), (12.0, 11.0), back=True)
    run.motion(4500, (-65.0, -115.0), (11.0, 10.0), back=True)
    run.motion(2200, (-115.0, -65.0), (10.0, 10.0))
    return run.finish(rec)


@scenario("11_high_hill_overlook")
def high_hill_overlook(run: Run) -> dict:
    run.log("Scenario 11: Standing high on hill overlooking meadow & valley ...")
    run.setup("square")
    # The hilltop at x=188.5, z=-38.5 sits 25 blocks above the meadow to inspect high-overlook terrain anchoring.
    run.tp("world", 188.5, run.owY + 25, -38.5, -25.0, 14.0)
    rec = run.recorder("11_high_hill_overlook.mp4")
    rec.start()
    # Pan from south-east along the wall over the hill edge, meadow and valley, to east straight at the ridge.
    run.motion(3600, (-15.0, -115.0), (18.0, 6.0))
    # Step to the forward crest closer to the border wall (x=194.5, z=-34.5) and look down the hill edge.
    run.tp("world", 194.5, run.owY + 22, -34.5, -18.0, 16.0)
    run.motion(3200, (-12.0, -85.0), (18.0, 8.0))
    looks = run.looks("world", (194.5, -34.5), (165.0, -20.0), run.owY + 12)
    return run.finish(rec, looks=looks)


@scenario("12_hill_edge")
def hill_edge(run: Run) -> dict:
    run.log("Scenario 12: Hill edge slope continuity (near + side overview) ...")
    run.setup("square")
    # Near view standing on the slope right beside the wall. The slope height comes from the generated terrain.
    run.tp("world", 195.5, run.ground(195.5, -25.5), -25.5, -25.0, 10.0)
    rec = run.recorder("12_hill_edge.mp4")
    rec.start()
    run.motion(2800, (-15.0, -150.0), (10.0, -2.0))
    # Side overview from the meadow (x=176.5, z=-10.5) showing the full slope climbing up the hill.
    run.tp("world", 176.5, run.owY + 2, -10.5, -145.0, -8.0)
    run.motion(3000, (-155.0, -95.0), (-10.0, 0.0))
    looks = run.looks("world", (200.5, -25.5), (170.0, -10.0), run.owY + 7)
    return run.finish(rec, looks=looks)


@scenario("13_valley")
def valley(run: Run) -> dict:
    run.log("Scenario 13: Valley dip & climb (rim + valley floor) ...")
    run.setup("square")
    # Rim overlooking the valley (x=191.5, z=25.5, looking south-east across z=27..86).
    run.tp("world", 191.5, run.owY + 1, 25.5, -22.0, 10.0)
    rec = run.recorder("13_valley.mp4")
    rec.start()
    run.motion(3000, (-15.0, -65.0), (12.0, 6.0))
    # Down inside the valley floor looking north and south along both slopes.
    run.tp("world", 191.5, run.owY - 14, 52.5, -145.0, -6.0)
    run.motion(3200, (-155.0, -25.0), (-6.0, -6.0))
    looks = run.looks("world", (200.5, 55.5), (190.0, 25.0), run.owY - 8)
    return run.finish(rec, looks=looks)


@scenario("14_detail_distance_walk")
def detail_distance_walk(run: Run) -> dict:
    run.log("Scenario 14: Walk along wall across detail-level distances (2m -> 95m) ...")
    run.setup("square")
    # Start very close (2.5 m from the wall at x=198.0) to inspect the close block-grid fade-in.
    run.tp("world", 198.0, run.owY, -4.5, -70.0, 2.0)
    rec = run.recorder("14_detail_distance_walk.mp4")
    rec.start()
    # Walk along the wall up close (2.5 m), then back smoothly to about 10 m.
    run.motion(1800, (-70.0, -90.0), (2.0, 2.0), right=True)
    run.motion(2200, (-90.0, -80.0), (2.0, 2.0), back=True)
    # Medium distance (about 34 m, across the 32 m quantize boundary) walking parallel.
    run.tp("world", 166.5, run.owY, -4.5, -75.0, 2.0)
    run.motion(2400, (-75.0, -105.0), (2.0, 2.0), right=True)
    # Far-mid distance (about 52 m, across the 48 m particle boundary).
    run.tp("world", 148.5, run.owY, -4.5, -75.0, 2.0)
    run.motion(2200, (-75.0, -105.0), (2.0, 2.0), right=True)
    # Far distance (about 85 m) to test far visibility and the horizon fade.
    run.tp("world", 115.5, run.owY, -2.5, -75.0, 2.0)
    run.motion(2400, (-75.0, -105.0), (2.0, 2.0))
    return run.finish(rec)
