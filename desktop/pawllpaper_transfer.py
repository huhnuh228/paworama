#!/usr/bin/env python3
"""Send complete Wallpaper Engine projects to Paworama without a Steam login.

Examples:
  python3 desktop/pawllpaper_transfer.py ./my-project --method folder --destination ~/Phone
  python3 desktop/pawllpaper_transfer.py ./my-project --method adb --device SERIAL
  python3 desktop/pawllpaper_transfer.py ./my-project --method kdeconnect --device DEVICE_ID
  python3 desktop/pawllpaper_transfer.py --workshop-root /path/to/431960 --item 1184945377 --method adb --device SERIAL

Steam downloads stay on desktop. This tool packages files already on disk.
On the phone, open Devices > Import project ZIP and choose the received file.
Only Python's standard library is required for packaging/folder transfer.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shlex
import shutil
import subprocess
import tempfile
import zipfile

def project_files(root: Path) -> tuple[dict, list[Path]]:
    if root.is_symlink():
        raise ValueError("Project root must not be a symbolic link")
    root = root.resolve(strict=True)
    manifest = root / "project.json"
    if manifest.stat().st_size > 1024**2:
        raise ValueError("project.json exceeds 1 MiB")
    metadata = json.loads(manifest.read_text(encoding="utf-8-sig"))
    if metadata.get("type", "").lower() not in {"scene", "video", "image", "web", "application"}:
        raise ValueError("Unsupported project type")
    entry = str(metadata.get("file", "")).replace("\\", "/")
    if not entry or any(part in {"", ".", ".."} for part in entry.split("/")) or entry.startswith("/") or ":" in entry:
        raise ValueError("Invalid project entry path")
    if not (root / entry).is_file() or not (root / entry).resolve().is_relative_to(root):
        raise ValueError("Project entry file is missing or outside the project")
    files = []
    seen = set()
    total = 0
    for path in sorted(root.rglob("*")):
        if path.is_symlink():
            raise ValueError(f"Symbolic links are not supported: {path.relative_to(root)}")
        if not path.is_file():
            continue
        relative = path.relative_to(root).as_posix()
        if len(relative) > 1024 or len(path.relative_to(root).parts) > 33 or "\\" in relative or ":" in relative:
            raise ValueError(f"Unsupported filename: {relative}")
        if relative.casefold() in seen:
            raise ValueError(f"Conflicting filename: {relative}")
        seen.add(relative.casefold())
        total += path.stat().st_size
        files.append(path)
        if len(files) > 20_000 or total > 4 * 1024**3:
            raise ValueError("Project exceeds the phone import limits (20,000 files / 4 GiB)")
    return metadata, files


def package_project(root: Path, output: Path) -> tuple[Path, str]:
    root = root.resolve(strict=True)
    metadata, files = project_files(root)
    title = re.sub(r"[^\w .()-]+", "_", str(metadata.get("title") or root.name), flags=re.UNICODE).strip(" .")[:90] or "Wallpaper"
    suffix = f" {root.name}" if root.name.isascii() and root.name.isdigit() else ""
    output.mkdir(parents=True, exist_ok=True)
    if output.resolve().is_relative_to(root):
        raise ValueError("Choose an output folder outside the source project")
    with tempfile.NamedTemporaryFile(dir=output, suffix=".part", delete=False) as temporary:
        staging = Path(temporary.name)
    try:
        with zipfile.ZipFile(staging, "w", zipfile.ZIP_DEFLATED, compresslevel=1) as archive:
            for index, file in enumerate(files, 1):
                archive.write(file, file.relative_to(root).as_posix())
                print(f"Packing {index}/{len(files)}: {file.relative_to(root)}", flush=True)
        with staging.open("rb") as stream:
            digest = hashlib.file_digest(stream, "sha256").hexdigest()
        destination = output / f"{title}{suffix} {digest[:12]}.zip"
        os.replace(staging, destination)
        return destination, digest
    finally:
        staging.unlink(missing_ok=True)


def run(command: list[str], timeout: int = 300) -> None:
    subprocess.run(command, check=True, timeout=timeout)


def send(archive: Path, digest: str, method: str, device: str | None, destination: str | None) -> None:
    if method == "folder":
        print(f"Ready: {archive}\nSHA-256: {digest}")
    elif method == "adb":
        if not device:
            raise ValueError("Specify --device SERIAL; list devices with adb devices")
        directory = destination or "/sdcard/Download/Pawllpaper"
        final = directory.rstrip("/") + "/" + archive.name
        temporary = final + ".part"
        run(["adb", "-s", device, "shell", "mkdir -p " + shlex.quote(directory)])
        try:
            run(["adb", "-s", device, "push", str(archive), temporary], timeout=1800)
            result = subprocess.run(["adb", "-s", device, "shell", "sha256sum " + shlex.quote(temporary)], check=True, capture_output=True, text=True, timeout=60)
            if result.stdout.split()[0] != digest:
                raise ValueError("Phone checksum did not match; incomplete archive removed")
            run(["adb", "-s", device, "shell", "mv -f " + shlex.quote(temporary) + " " + shlex.quote(final)])
        except BaseException:
            subprocess.run(["adb", "-s", device, "shell", "rm -f " + shlex.quote(temporary)], timeout=30, check=False)
            raise
        print(f"Transferred and verified: {final}")
    elif method == "kdeconnect":
        if not device:
            raise ValueError("Specify --device DEVICE_ID from kdeconnect-cli -a --id-name-only")
        cache = Path.home() / ".cache" / "pawllpaper" / "outbox"
        cache.mkdir(parents=True, exist_ok=True)
        staged = cache / archive.name
        if staged.resolve() != archive.resolve():
            shutil.copyfile(archive, staged)
        run(["kdeconnect-cli", "-d", device, "--share", str(staged)], timeout=60)
        print(f"Queued in KDE Connect. Retained archive: {staged}")
    print("On your phone: Paworama > Devices > Import > Import project ZIP.")


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("project", type=Path, nargs="?")
    parser.add_argument("--workshop-root", type=Path)
    parser.add_argument("--item", help="Workshop item ID or its public HTTPS details link")
    parser.add_argument("--method", choices=["folder", "adb", "kdeconnect"], default="folder")
    parser.add_argument("--device")
    parser.add_argument("--destination", help="Folder output, or adb device directory")
    args = parser.parse_args()
    try:
        root = args.project
        if args.item:
            from urllib.parse import urlparse, parse_qs
            item = args.item
            if item.startswith("https://"):
                url = urlparse(item)
                if url.hostname not in {"steamcommunity.com", "www.steamcommunity.com"} or url.path.rstrip("/") not in {"/sharedfiles/filedetails", "/workshop/filedetails"}:
                    raise ValueError("Expected a Steam Workshop details link")
                ids = parse_qs(url.query).get("id", [])
                item = ids[0] if len(ids) == 1 else ""
            if not item.isascii() or not item.isdigit() or not 0 < int(item) < 2**64 or args.workshop_root is None:
                raise ValueError("Use --workshop-root with a valid Workshop item ID or link")
            root = args.workshop_root / str(int(item))
        if root is None:
            raise ValueError("Provide a project folder or --workshop-root and --item")
        output = Path(args.destination).expanduser() if args.method == "folder" and args.destination else Path.home() / ".cache" / "pawllpaper" / "outbox"
        archive, digest = package_project(root, output)
        send(archive, digest, args.method, args.device, args.destination)
    except (ValueError, OSError, subprocess.SubprocessError, KeyError) as error:
        parser.exit(1, f"Transfer failed: {error}\n")


if __name__ == "__main__":
    main()
