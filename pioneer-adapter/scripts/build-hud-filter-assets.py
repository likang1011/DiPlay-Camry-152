#!/usr/bin/env python3
"""Package a pinned standalone injector; no frida-server, bridge, or host Python at runtime.
Hardened for Windows/Linux/macOS with UTF-8 explicit IO and urllib fallback.
"""
import hashlib
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import urllib.request

root = Path(__file__).resolve().parents[1]
version = "17.9.1"
digest = "7569bd8f9016eba5ba30a082a5db85ef4aa93ef10dbc4d464a26582731d0b7db"
cache = Path(os.environ.get("GRADLE_USER_HOME", str(Path.home() / ".gradle"))) / "caches" / "diplay-hud-filter"
cache.mkdir(parents=True, exist_ok=True)
archive = cache / f"frida-inject-{version}-android-arm.xz"
url = f"https://github.com/frida/frida/releases/download/{version}/{archive.name}"

if not archive.exists() or hashlib.sha256(archive.read_bytes()).hexdigest() != digest:
    with tempfile.NamedTemporaryFile(dir=cache, delete=False) as download:
        path = Path(download.name)
    try:
        if shutil.which("curl"):
            subprocess.run(
                ["curl", "--fail", "--location", "--silent", "--show-error", "--max-time", "180", url, "--output", str(path)],
                check=True,
            )
        else:
            urllib.request.urlretrieve(url, str(path))
        if hashlib.sha256(path.read_bytes()).hexdigest() != digest:
            raise RuntimeError("HUD injector checksum mismatch")
        path.replace(archive)
    finally:
        path.unlink(missing_ok=True)

output = root / "build" / "generated" / "hud-filter-assets"
output.mkdir(parents=True, exist_ok=True)
for stale in output.iterdir():
    if stale.is_file() and stale.name in {"pioneer-hud-injector", "pioneer-hud-injector.xz"}:
        stale.unlink()

payload = archive.read_bytes()
if payload[:6] != b"\xfd7zXZ\x00":
    raise RuntimeError("Expected the verified ARM32 injector archive")
(output / "pioneer-hud-injector.xz").write_bytes(payload)

source = root / "src" / "main" / "hud-filter"
lease_js = (source / "lease-policy.js").read_text(encoding="utf-8")
agent_js = (source / "agent.js").read_text(encoding="utf-8")
(output / "pioneer-hud-filter.js").write_text(lease_js + "\n" + agent_js, encoding="utf-8")
(output / "pioneer-hud-filter-LICENSE").write_bytes((source / "FRIDA-LICENSE").read_bytes())
print("HUD standalone injector archive bytes=" + str(len(payload)))
