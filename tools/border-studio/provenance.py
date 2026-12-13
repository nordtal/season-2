"""Source state, builds, the Paper pin and the hashes of the artifacts a recording used."""

import hashlib
import json
import os
import re
import subprocess
import tomllib
import urllib.request
from pathlib import Path

FILL_API = "https://fill.papermc.io/v3/projects/paper/versions/{version}/builds/{build}"
USER_AGENT = "nordtal-border-studio"
PAPER_PIN = re.compile(r"^(?P<version>\d+(?:\.\d+)+)\.build\.(?P<build>\d+)(?:-[A-Za-z]+)?$")


def run_checked(cmd: list[str], cwd: Path) -> str:
    result = subprocess.run(cmd, cwd=cwd, capture_output=True, text=True, check=False)
    if result.returncode != 0:
        raise RuntimeError(f"{' '.join(cmd)} failed in {cwd} (rc={result.returncode}):\n{result.stderr.strip()}")
    return result.stdout


def worktree_state(worktree: Path) -> dict:
    commit = run_checked(["git", "rev-parse", "HEAD"], worktree).strip()
    porcelain = run_checked(["git", "status", "--porcelain"], worktree)
    return {"commit": commit, "dirty": bool(porcelain.strip()), "changes": porcelain.splitlines()}


def require_clean(state: dict, allow_dirty: bool) -> None:
    if state["dirty"] and not allow_dirty:
        shown = "\n".join(state["changes"][:20])
        raise SystemExit(f"Worktree is dirty, so the clips would not match a commit. Commit or pass --allow-dirty:\n{shown}")


def build_worktree(worktree: Path) -> None:
    """Builds the SMP jar, the resource pack and the harness jars the recording needs."""
    subprocess.run(["sh", "gradlew", ":smp:assemble", ":resource-pack:assemble"], cwd=worktree, check=True)
    subprocess.run(["bash", "tools/border-studio/compile_harness.sh"], cwd=worktree, check=True)


def project_version(worktree: Path) -> str:
    """Reads the Gradle project version that names the SMP jar and the pack zip."""
    for line in (worktree / "gradle.properties").read_text(encoding="utf-8").splitlines():
        key, sep, value = line.partition("=")
        if sep and key.strip() == "version" and value.strip():
            return value.strip()
    raise RuntimeError(f"No version in {worktree / 'gradle.properties'}")


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            digest.update(chunk)
    return digest.hexdigest()


def paper_pin(worktree: Path) -> tuple[str, int]:
    """Reads the Minecraft version and the build of the Paper pin in the version catalog of the worktree."""
    with open(worktree / "gradle" / "libs.versions.toml", "rb") as f:
        pinned = tomllib.load(f)["versions"]["paper"]
    match = PAPER_PIN.match(pinned)
    if not match:
        raise RuntimeError(f"Cannot read a Paper version and build from the catalog pin {pinned!r}")
    return match["version"], int(match["build"])


def ensure_paper(server_dir: Path, version: str, build: int) -> Path:
    """Returns the cached Paper jar of the build and downloads it when it is missing, after checking its SHA-256."""
    target = server_dir / f"paper-{version}-{build}.jar"
    if target.is_file():
        return target
    request = urllib.request.Request(FILL_API.format(version=version, build=build), headers={"User-Agent": USER_AGENT})
    with urllib.request.urlopen(request, timeout=30) as resp:
        download = json.load(resp)["downloads"]["server:default"]
    expected = download["checksums"]["sha256"]
    server_dir.mkdir(parents=True, exist_ok=True)
    part = target.with_name(f"{target.name}.part-{os.getpid()}")
    digest = hashlib.sha256()
    try:
        download_request = urllib.request.Request(download["url"], headers={"User-Agent": USER_AGENT})
        with urllib.request.urlopen(download_request, timeout=60) as resp, open(part, "wb") as out:
            for chunk in iter(lambda: resp.read(1 << 20), b""):
                digest.update(chunk)
                out.write(chunk)
        if digest.hexdigest() != expected:
            raise RuntimeError(f"Paper {version} build {build}: SHA-256 {digest.hexdigest()} differs from {expected}")
        os.replace(part, target)
    finally:
        part.unlink(missing_ok=True)
    return target
