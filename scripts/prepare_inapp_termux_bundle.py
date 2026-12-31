#!/usr/bin/env python3
"""Downloads and packs an offline Termux Linux bootstrap + core packages bundle into APK assets.

Usage:
    python3 scripts/prepare_inapp_termux_bundle.py arm64
    python3 scripts/prepare_inapp_termux_bundle.py x86_64
"""

from __future__ import annotations

import concurrent.futures
import hashlib
import io
import json
import os
import re
import sys
import tarfile
import urllib.request
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
RELEASES_API = "https://api.github.com/repos/termux/termux-packages/releases?per_page=20"
BOOTSTRAP_TAG_RE = re.compile(r"^bootstrap-\d{4}\.\d{2}\.\d{2}-r\d+\+apt\.android-7$")
APT_MIRRORS = [
    "https://packages-cf.termux.dev/apt/termux-main",
    "https://grimler.se/termux/termux-main",
    "https://packages.termux.dev/apt/termux-main",
]
CORE_PACKAGES = [
    "git",
    "zsh",
    "ripgrep",
    "openssh",
    "zip",
    "unzip",
    "curl",
    "python",
    "python-pip",
    "nodejs",
    "npm",
    "pnpm",
    "termux-api",
]
ZSH_PLUGINS = [
    ("zsh-autosuggestions", "85919cd1ffa7d2d5412f6d3fe437ebdbeeec4fc5"),
    ("zsh-syntax-highlighting", "0bfcb582e71d3abe604ce67bc0fe5a21f377507e"),
]


def http_get(url: str, headers: dict[str, str] | None = None, timeout: int = 60) -> bytes:
    merged_headers = {"User-Agent": "Openagent-BundleBuilder/1.0"}
    token = os.environ.get("GH_TOKEN") or os.environ.get("GITHUB_TOKEN")
    if token and "api.github.com" in url:
        merged_headers["Authorization"] = f"Bearer {token}"
    if headers:
        merged_headers.update(headers)
    req = urllib.request.Request(url, headers=merged_headers)
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        return resp.read()


def find_latest_bootstrap(termux_arch: str) -> tuple[str, str, int, str]:
    asset_name = f"bootstrap-{termux_arch}.zip"
    data = json.loads(http_get(RELEASES_API, {"Accept": "application/vnd.github+json"}).decode("utf-8"))
    for rel in data:
        tag = rel.get("tag_name", "")
        if rel.get("draft") or rel.get("prerelease") or not BOOTSTRAP_TAG_RE.match(tag):
            continue
        for asset in rel.get("assets", []):
            if asset.get("name") == asset_name and asset.get("state") == "uploaded":
                digest = asset.get("digest", "")
                if not digest.startswith("sha256:"):
                    continue
                return tag, asset["browser_download_url"], int(asset["size"]), digest.split(":", 1)[1]
    raise RuntimeError(f"Could not locate official Termux {asset_name} release")


def download_verified_file(url: str, dest: Path, expected_sha256: str | None = None) -> bytes:
    dest.parent.mkdir(parents=True, exist_ok=True)
    raw = http_get(url, timeout=180)
    if expected_sha256:
        got = hashlib.sha256(raw).hexdigest()
        if got.lower() != expected_sha256.lower():
            raise RuntimeError(f"SHA-256 mismatch for {url}: got {got}, want {expected_sha256}")
    dest.write_bytes(raw)
    return raw


def parse_stanzas(text: str) -> list[dict[str, str]]:
    stanzas: list[dict[str, str]] = []
    cur: dict[str, str] = {}
    last_key = ""
    for line in text.splitlines():
        if not line.strip():
            if cur:
                stanzas.append(cur)
                cur = {}
                last_key = ""
            continue
        if line[0].isspace() and last_key:
            cur[last_key] = cur[last_key] + "\n" + line.strip()
        elif ":" in line:
            k, v = line.split(":", 1)
            last_key = k.strip()
            cur[last_key] = v.strip()
    if cur:
        stanzas.append(cur)
    return stanzas


def installed_in_bootstrap(bootstrap_bytes: bytes) -> set[str]:
    installed: set[str] = set()
    with zipfile.ZipFile(io.BytesIO(bootstrap_bytes)) as zf:
        for name in zf.namelist():
            if name.endswith("var/lib/dpkg/status"):
                raw = zf.read(name).decode("utf-8", errors="replace")
                for st in parse_stanzas(raw):
                    if "installed" in st.get("Status", "") and "Package" in st:
                        installed.add(st["Package"])
                break
    return installed


def parse_dep_names(dep_field: str) -> list[str]:
    names: list[str] = []
    for part in dep_field.split(","):
        part = part.strip()
        if not part:
            continue
        # Pick the primary non-virtual alternative first
        first_alt = part.split("|")[0].strip()
        pkg = re.split(r"[\s(:]", first_alt, maxsplit=1)[0].strip()
        if pkg:
            names.append(pkg)
    return names


def fetch_apt_index(termux_arch: str) -> tuple[str, bytes, bytes]:
    for mirror in APT_MIRRORS:
        try:
            release = http_get(f"{mirror}/dists/stable/Release", timeout=30)
            packages = http_get(f"{mirror}/dists/stable/main/binary-{termux_arch}/Packages", timeout=90)
            if len(packages) > 100_000:
                return mirror, release, packages
        except Exception as exc:
            print(f"Mirror {mirror} skipped: {exc}", file=sys.stderr)
    raise RuntimeError("Failed fetching Termux APT Packages index from all mirrors")


def pack_offline_debs(termux_arch: str, assets_dir: Path, bootstrap_bytes: bytes) -> None:
    mirror, release_bytes, packages_bytes = fetch_apt_index(termux_arch)
    base_installed = installed_in_bootstrap(bootstrap_bytes)
    print(f"Bootstrap preinstalled packages: {len(base_installed)}")

    index: dict[str, dict[str, str]] = {}
    provides: dict[str, str] = {}
    for st in parse_stanzas(packages_bytes.decode("utf-8", errors="replace")):
        pkg = st.get("Package")
        if not pkg:
            continue
        index[pkg] = st
        for prov in parse_dep_names(st.get("Provides", "")):
            provides.setdefault(prov, pkg)

    needed: list[str] = []
    seen: set[str] = set()
    queue = list(CORE_PACKAGES)
    while queue:
        raw_name = queue.pop(0)
        name = raw_name if raw_name in index else provides.get(raw_name, raw_name)
        if name in seen or name in base_installed:
            continue
        st = index.get(name)
        if not st:
            continue
        seen.add(name)
        needed.append(name)
        for field in ("Pre-Depends", "Depends"):
            for dep in parse_dep_names(st.get(field, "")):
                if dep not in seen and dep not in base_installed:
                    queue.append(dep)

    print(f"Resolved {len(needed)} offline .deb packages from {mirror}")

    def download_deb(pkg: str) -> tuple[str, bytes]:
        st = index[pkg]
        rel_path = st["Filename"]
        expected = st.get("SHA256")
        raw = http_get(f"{mirror}/{rel_path}", timeout=120)
        if expected:
            got = hashlib.sha256(raw).hexdigest()
            if got.lower() != expected.lower():
                raise RuntimeError(f"SHA-256 mismatch for {pkg} ({rel_path})")
        version = st["Version"].replace(":", "%3a")
        arch = st["Architecture"]
        apt_cache_name = f"{pkg}_{version}_{arch}.deb"
        return apt_cache_name, raw

    debs_out = assets_dir / f"termux-debs-{termux_arch}.tar.xz"
    with tarfile.open(debs_out, "w:xz") as tf:
        with concurrent.futures.ThreadPoolExecutor(max_workers=8) as pool:
            for fname, payload in pool.map(download_deb, needed):
                ti = tarfile.TarInfo(name=fname)
                ti.size = len(payload)
                ti.mode = 0o644
                tf.addfile(ti, io.BytesIO(payload))
    print(f"Wrote {debs_out} ({debs_out.stat().st_size / 1048576:.2f} MB)")

    host_slug = mirror.removeprefix("https://").replace("/", "_")
    lists_out = assets_dir / f"termux-apt-lists-{termux_arch}.tar.xz"
    with tarfile.open(lists_out, "w:xz") as tf:
        for name, raw in (
            (f"{host_slug}_dists_stable_Release", release_bytes),
            (f"{host_slug}_dists_stable_main_binary-{termux_arch}_Packages", packages_bytes),
        ):
            ti = tarfile.TarInfo(name=name)
            ti.size = len(raw)
            ti.mode = 0o644
            tf.addfile(ti, io.BytesIO(raw))
    print(f"Wrote {lists_out} ({lists_out.stat().st_size / 1048576:.2f} MB)")


def pack_zsh_plugins(assets_dir: Path) -> None:
    out = assets_dir / "termux-zsh-plugins.tar.xz"
    with tarfile.open(out, "w:xz") as tf:
        for name, rev in ZSH_PLUGINS:
            url = f"https://github.com/zsh-users/{name}/archive/{rev}.tar.gz"
            raw = http_get(url, timeout=60)
            with tarfile.open(fileobj=io.BytesIO(raw), mode="r:gz") as src:
                for member in src.getmembers():
                    parts = member.name.split("/", 1)
                    if len(parts) < 2 or not parts[1]:
                        continue
                    rel = f"{name}/{parts[1]}"
                    data = src.extractfile(member) if member.isfile() else None
                    member_copy = tarfile.TarInfo(name=rel)
                    member_copy.size = member.size
                    member_copy.mode = member.mode
                    member_copy.type = member.type
                    member_copy.linkname = member.linkname
                    tf.addfile(member_copy, data)
    print(f"Wrote {out} ({out.stat().st_size / 1024:.1f} KB)")


def pack_pnpm(assets_dir: Path) -> None:
    meta = json.loads(http_get("https://registry.npmjs.org/pnpm/latest", timeout=30).decode("utf-8"))
    tarball_url = meta["dist"]["tarball"]
    out = assets_dir / "pnpm-latest.tgz"
    download_verified_file(tarball_url, out)
    print(f"Wrote {out} ({out.stat().st_size / 1048576:.2f} MB)")


def main() -> int:
    if len(sys.argv) != 2 or sys.argv[1] not in ("arm64", "x86_64"):
        print("Usage: prepare_inapp_termux_bundle.py <arm64|x86_64>", file=sys.stderr)
        return 2
    target_abi = sys.argv[1]
    termux_arch = "aarch64" if target_abi == "arm64" else "x86_64"
    assets_dir = ROOT / "app" / "src" / "abi" / target_abi / "assets"
    assets_dir.mkdir(parents=True, exist_ok=True)

    tag, url, size, digest = find_latest_bootstrap(termux_arch)
    bootstrap_path = assets_dir / f"termux-bootstrap-{termux_arch}.zip"
    print(f"Downloading {tag} ({termux_arch}, {size / 1048576:.2f} MB)...")
    bootstrap_bytes = download_verified_file(url, bootstrap_path, digest)
    (assets_dir / f"termux-bootstrap-meta-{termux_arch}.json").write_text(
        json.dumps({"tag": tag, "arch": termux_arch, "size": size, "digest": digest}, indent=2) + "\n",
        encoding="utf-8",
    )
    pack_offline_debs(termux_arch, assets_dir, bootstrap_bytes)
    pack_zsh_plugins(assets_dir)
    pack_pnpm(assets_dir)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
