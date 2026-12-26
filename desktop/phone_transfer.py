"""Send complete Wallpaper Engine projects to an Android phone from Linux.

Wallpaper Engine's own phone transfer only exists on Windows, so this module
does the equivalent with open tools. Existing copy methods:

  adb          USB or wireless debugging.  Needs `adb` (android-tools).
  kdeconnect   Wireless, no developer mode.  Needs `kdeconnect-cli` + the app.
  folder       Copies into a local folder (sync it with Syncthing, mount the
               phone over MTP, etc.).

LAN pairing:

  serve         advertises this computer to both apps; enter the printed PIN on
                the phone. Requires OpenSSL, but no ADB, KDE Connect or Steam login.
                Complete projects are sent as ZIP (Paworama) or MPKG (original).
                Assets are not converted; playback depends on the target renderer.

Copy modes:

  send          complete projects by default; standalone files remain supported
  send-project  explicit alias for whole Wallpaper Engine project folders — scene, web,
                application and video alike. project.json and all assets are
                copied, so nothing is lost and a scene-capable phone app can
                use the project.

No Qt in here, so it can also be driven from the command line:

    python3 phone_transfer.py serve a_project/ another_project/
    python3 phone_transfer.py devices
    python3 phone_transfer.py send --method adb  a.mp4 b.mp4
    python3 phone_transfer.py send --method kdeconnect --device <id> a.mp4
    python3 phone_transfer.py send-project --method folder --device ~/Phone a_project/
    python3 phone_transfer.py send-project --method adb a_project/ another_project/
"""

from __future__ import annotations

import argparse
import json
import re
import shutil
import subprocess
import sys
from dataclasses import dataclass
from pathlib import Path
from typing import Callable, Iterable


ProgressFn = Callable[[int, int, str], None]


@dataclass
class Device:
    method: str
    ident: str
    name: str
    state: str = "ok"

    @property
    def usable(self) -> bool:
        return self.state in ("ok", "device")

    @property
    def label(self) -> str:
        note = "" if self.usable else f"  ({self.state})"
        return f"{self.name}{note}"


@dataclass
class Result:
    sent: list[str]
    failed: list[tuple[str, str]]

    @property
    def ok(self) -> bool:
        return not self.failed


@dataclass
class Project:
    """A whole Wallpaper Engine project directory, not just its video file."""
    path: Path
    title: str
    wid: str
    kind: str
    files: list[Path]

    @property
    def label(self) -> str:
        base = re.sub(r"[^\w\-. ()\[\]]+", "_", self.title, flags=re.UNICODE).strip(" ._")
        base = re.sub(r"\s+", " ", base)[:80] or self.path.name
        if self.wid:
            base = f"{base} [{self.wid}]"
        return base

    @property
    def media(self) -> list[Path]:
        return [
            file for file in self.files
            if file.suffix.lower() in {".mp4", ".webm", ".mkv", ".mov", ".3gp", ".avi", ".m4v"}
        ]


class TransferError(RuntimeError):
    pass


def have_adb() -> bool:
    return shutil.which("adb") is not None


def have_kdeconnect() -> bool:
    return shutil.which("kdeconnect-cli") is not None


def have_ffmpeg() -> bool:
    return shutil.which("ffmpeg") is not None


def _run(cmd: list[str], timeout: float = 30.0) -> subprocess.CompletedProcess:
    return subprocess.run(cmd, capture_output=True, text=True, timeout=timeout)


def list_adb_devices() -> list[Device]:
    if not have_adb():
        return []
    try:
        proc = _run(["adb", "devices", "-l"], timeout=15)
    except (subprocess.SubprocessError, OSError):
        return []
    out: list[Device] = []
    for line in proc.stdout.splitlines()[1:]:
        line = line.strip()
        if not line or line.startswith("*"):
            continue
        parts = line.split()
        if len(parts) < 2:
            continue
        serial, state = parts[0], parts[1]
        model = ""
        for p in parts[2:]:
            if p.startswith("model:"):
                model = p.split(":", 1)[1].replace("_", " ")
        name = model or serial
        if model and serial not in model:
            name = f"{model} [{serial}]"
        out.append(Device("adb", serial, name, state))
    return out


def list_kdeconnect_devices() -> list[Device]:
    """Paired + reachable KDE Connect devices."""
    if not have_kdeconnect():
        return []
    try:
        proc = _run(["kdeconnect-cli", "-a", "--id-name-only"], timeout=15)
    except (subprocess.SubprocessError, OSError):
        return []
    out: list[Device] = []
    for line in proc.stdout.splitlines():
        line = line.strip()
        if not line:
            continue
        ident, _, name = line.partition(" ")
        out.append(Device("kdeconnect", ident, name.strip() or ident))
    return out


def list_devices() -> list[Device]:
    return list_adb_devices() + list_kdeconnect_devices()


def adb_pair(host_port: str, code: str) -> str:
    """`adb pair` for Android 11+ wireless debugging. Returns adb's message."""
    proc = _run(["adb", "pair", host_port, code], timeout=30)
    msg = (proc.stdout + proc.stderr).strip()
    if proc.returncode != 0 or "Successfully" not in msg:
        raise TransferError(msg or "adb pair failed")
    return msg


def adb_connect(host_port: str) -> str:
    proc = _run(["adb", "connect", host_port], timeout=20)
    msg = (proc.stdout + proc.stderr).strip()
    if "connected" not in msg.lower() or "cannot" in msg.lower() or "failed" in msg.lower():
        raise TransferError(msg or "adb connect failed")
    return msg


def friendly_name(path: str) -> str:
    """Readable filename for the phone.

    Workshop videos are usually called things like `1234567.mp4` inside a
    numbered folder, which is useless on a phone. Use the project title.
    """
    p = Path(path)
    title = ""
    project = p.parent / "project.json"
    if project.is_file():
        try:
            import json
            title = str(json.loads(project.read_text(encoding="utf-8")).get("title") or "")
        except (OSError, ValueError):
            title = ""
    base = title or p.stem
    base = re.sub(r"[^\w\-. ()\[\]]+", "_", base, flags=re.UNICODE).strip(" ._")
    base = re.sub(r"\s+", " ", base)[:80] or p.stem
    wid = p.parent.name
    if wid.isdigit():
        base = f"{base} [{wid}]"
    return base + p.suffix.lower()


def check_wallpaper_type(path: str) -> str | None:
    """Validate transfer input, without confusing renderer support with file transfer."""
    try:
        if read_project(path) is not None:
            return None
    except (OSError, TransferError) as error:
        return str(error)
    p = Path(path).expanduser()
    return None if p.is_file() else "file or project folder is missing"


def convert_for_android(src: str, dst_dir: Path, progress: ProgressFn | None = None) -> str:
    """Re-encode to H.264/AAC mp4. Used for avi/m4v/odd codecs."""
    if not have_ffmpeg():
        raise TransferError("ffmpeg is needed to convert this format")
    dst_dir.mkdir(parents=True, exist_ok=True)
    out = dst_dir / (Path(friendly_name(src)).stem + ".mp4")
    cmd = ["ffmpeg", "-y", "-loglevel", "error", "-i", src,
           "-c:v", "libx264", "-preset", "fast", "-crf", "23",
           "-pix_fmt", "yuv420p", "-c:a", "aac", "-b:a", "128k",
           "-movflags", "+faststart", str(out)]
    proc = subprocess.run(cmd, capture_output=True, text=True)
    if proc.returncode != 0 or not out.is_file():
        raise TransferError(proc.stderr.strip()[-300:] or "ffmpeg failed")
    return str(out)


def _codec_is_android_safe(path: str) -> bool:
    """True if ffprobe says H.264/HEVC/VP9 video. VP8/AV1/ProRes etc. are risky."""
    if not shutil.which("ffprobe"):
        return True
    try:
        proc = _run(["ffprobe", "-v", "error", "-select_streams", "v:0",
                     "-show_entries", "stream=codec_name", "-of",
                     "default=nw=1:nk=1", path], timeout=15)
    except (subprocess.SubprocessError, OSError):
        return True
    return proc.stdout.strip().lower() in {"h264", "hevc", "vp9", ""}


def read_project(path: str | Path) -> Project | None:
    """Read a Wallpaper Engine project folder (anything containing project.json)."""
    selected = Path(path).expanduser()
    if not selected.exists():
        return None
    if selected.is_symlink():
        raise TransferError("symbolic links are not transferred; choose the project itself")
    start = selected if selected.is_dir() else selected.parent
    root = next((candidate for candidate in (start, *start.parents) if (candidate / "project.json").is_file()), None)
    if root is None:
        return None
    meta = root / "project.json"
    try:
        data = json.loads(meta.read_text(encoding="utf-8-sig"))
        if not isinstance(data, dict):
            data = {}
    except (OSError, ValueError):
        data = {}
    title = str(data.get("title") or root.name)
    kind = str(data.get("type") or data.get("wallpaper_type") or "unknown")
    wid = root.name if root.name.isdigit() else ""
    files = []
    for child in sorted(root.rglob("*")):
        if child.is_symlink():
            raise TransferError(f"project contains a symbolic link: {child.relative_to(root)}")
        if child.is_file():
            files.append(child.relative_to(root))
    return Project(root.resolve(), title, wid, kind, files)


def read_projects(paths: Iterable[str]) -> tuple[list[Project], list[tuple[str, str]]]:
    """Resolve inputs to projects. Plain files stay supported for the legacy send mode."""
    projects: list[Project] = []
    problems: list[tuple[str, str]] = []
    for raw in paths:
        try:
            project = read_project(raw)
        except (OSError, TransferError) as error:
            problems.append((raw, str(error)))
            continue
        if project is None:
            problems.append((raw, "not a project folder (no project.json)"))
        else:
            if all(existing.path != project.path for existing in projects):
                projects.append(project)
    return projects, problems


def zip_project(project: Project, tmp: Path, progress: ProgressFn | None = None) -> str:
    """Package a project as one zip — kdeconnect-cli --share takes files, not dirs."""
    import zipfile
    tmp.mkdir(parents=True, exist_ok=True)
    out = tmp / (project.label + ".zip")
    with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as archive:
        for i, rel in enumerate(project.files):
            if progress:
                progress(i, len(project.files), f"Packing {rel}")
            archive.write(project.path / rel, f"{project.label}/{rel.as_posix()}")
    return str(out)


def _prepare(path: str, convert: bool, tmp: Path) -> str:
    ext = Path(path).suffix.lower()
    if convert and (ext in {".avi", ".m4v", ".mkv", ".mov"} or not _codec_is_android_safe(path)):
        return convert_for_android(path, tmp)
    return path


def send_adb(serial: str, files: Iterable[str], remote_dir: str = "/sdcard/Movies/WallpaperEngine",
             convert: bool = False, progress: ProgressFn | None = None,
             tmp_dir: Path | None = None) -> Result:
    import tempfile
    files = list(files)
    res = Result([], [])
    tmp = tmp_dir or Path(tempfile.mkdtemp(prefix="wm-phone-"))
    try:
        mk = _run(["adb", "-s", serial, "shell", "mkdir", "-p", _shq(remote_dir)], timeout=20)
        if mk.returncode != 0:
            raise TransferError((mk.stderr or mk.stdout).strip() or "cannot create folder on phone")
        for i, src in enumerate(files):
            name = friendly_name(src)
            if progress:
                progress(i, len(files), f"Sending {name}")
            try:
                local = _prepare(src, convert, tmp)
                remote = f"{remote_dir.rstrip('/')}/{friendly_name(local) if local != src else name}"
                proc = subprocess.run(["adb", "-s", serial, "push", local, remote],
                                      capture_output=True, text=True)
                if proc.returncode != 0:
                    raise TransferError((proc.stderr or proc.stdout).strip()[-200:])


                subprocess.run(["adb", "-s", serial, "shell",
                                "am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE"
                                f" -d {_shq('file://' + remote)}"],
                               capture_output=True, text=True)
                res.sent.append(src)
            except (TransferError, OSError, subprocess.SubprocessError) as exc:
                res.failed.append((src, str(exc)))
    finally:
        if tmp_dir is None:
            shutil.rmtree(tmp, ignore_errors=True)
    if progress:
        progress(len(files), len(files), "Done")
    return res


def _stage_dir() -> Path:
    """Persistent staging area for KDE Connect (transfers finish after we return)."""
    import os
    import time
    base = Path(os.environ.get("XDG_CACHE_HOME", Path.home() / ".cache")) / "wallpaper-manager" / "phone-stage"
    base.mkdir(parents=True, exist_ok=True)
    cutoff = time.time() - 24 * 3600
    for f in base.iterdir():
        try:
            if f.is_file() and f.stat().st_mtime < cutoff:
                f.unlink()
        except OSError:
            pass
    return base


def send_kdeconnect(device_id: str, files: Iterable[str], convert: bool = False,
                    progress: ProgressFn | None = None) -> Result:
    import tempfile
    files = list(files)
    res = Result([], [])
    stage = _stage_dir()
    tmp = Path(tempfile.mkdtemp(prefix="wm-phone-"))
    try:
        for i, src in enumerate(files):
            name = friendly_name(src)
            if progress:
                progress(i, len(files), f"Sending {name}")
            try:
                local = _prepare(src, convert, tmp)

                staged = stage / (friendly_name(local) if local != src else name)
                if staged.exists():
                    staged.unlink()
                if local == src:
                    try:
                        staged.hardlink_to(local)
                    except OSError:
                        shutil.copy2(local, staged)
                else:
                    shutil.move(local, staged)
                proc = _run(["kdeconnect-cli", "-d", device_id, "--share", str(staged)],
                            timeout=60)
                if proc.returncode != 0:
                    raise TransferError((proc.stderr or proc.stdout).strip()[-200:]
                                        or "kdeconnect-cli failed")
                res.sent.append(src)
            except (TransferError, OSError, subprocess.SubprocessError) as exc:
                res.failed.append((src, str(exc)))
    finally:
        shutil.rmtree(tmp, ignore_errors=True)
    if progress:
        progress(len(files), len(files), "Queued in KDE Connect")
    return res


def send_folder(dest: str, files: Iterable[str], convert: bool = False,
                progress: ProgressFn | None = None) -> Result:
    files = list(files)
    res = Result([], [])
    out = Path(dest).expanduser()
    out.mkdir(parents=True, exist_ok=True)
    for i, src in enumerate(files):
        name = friendly_name(src)
        if progress:
            progress(i, len(files), f"Copying {name}")
        try:
            suffix = Path(src).suffix.lower()
            if (
                convert
                and suffix in {".mp4", ".webm", ".mkv", ".mov", ".3gp", ".avi", ".m4v"}
                and (suffix in {".avi", ".m4v", ".mkv", ".mov"} or not _codec_is_android_safe(src))
            ):
                convert_for_android(src, out)
            else:
                shutil.copy2(src, out / name)
            res.sent.append(src)
        except (TransferError, OSError) as exc:
            res.failed.append((src, str(exc)))
    if progress:
        progress(len(files), len(files), "Done")
    return res


def send_projects_adb(serial: str, projects: Iterable[Project],
                      remote_root: str = "/sdcard/Movies/WallpaperEngine",
                      progress: ProgressFn | None = None) -> Result:
    """Copy complete project trees over adb, preserving every relative path."""
    projects = list(projects)
    res: Result = Result([], [])
    for i, project in enumerate(projects):
        if progress:
            progress(i, len(projects), f"Sending project {project.label}")
        try:
            dest = f"{remote_root.rstrip('/')}/{project.label}"
            mk = _run(["adb", "-s", serial, "shell", "mkdir", "-p", _shq(dest)], timeout=20)
            if mk.returncode != 0:
                raise TransferError((mk.stderr or mk.stdout).strip() or "cannot create project folder")
            for rel in project.files:
                parent = dest if rel.parent == Path(".") else f"{dest}/{rel.parent.as_posix()}"
                if parent != dest:
                    mk = _run(["adb", "-s", serial, "shell", "mkdir", "-p", _shq(parent)], timeout=20)
                    if mk.returncode != 0:
                        raise TransferError((mk.stderr or mk.stdout).strip() or "cannot create subfolder")
                remote = f"{dest}/{rel.as_posix()}"
                proc = subprocess.run(["adb", "-s", serial, "push", str(project.path / rel),
                                       _shq(remote)], capture_output=True, text=True)
                if proc.returncode != 0:
                    raise TransferError((proc.stderr or proc.stdout).strip()[-200:])

            for rel in project.media:
                remote_uri = "file://" + dest + "/" + rel.as_posix()
                subprocess.run(["adb", "-s", serial, "shell",
                                "am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE"
                                f" -d {_shq(remote_uri)}"], capture_output=True, text=True)
            res.sent.append(str(project.path))
        except (TransferError, OSError, subprocess.SubprocessError) as exc:
            res.failed.append((str(project.path), str(exc)))
    if progress:
        progress(len(projects), len(projects), "Done")
    return res


def send_projects_kdeconnect(device_id: str, projects: Iterable[Project],
                            progress: ProgressFn | None = None) -> Result:
    """Share each project as a zip; kdeconnect-cli --share cannot send directories."""
    import tempfile
    projects = list(projects)
    res: Result = Result([], [])
    stage = _stage_dir()
    tmp = Path(tempfile.mkdtemp(prefix="wm-phone-"))
    try:
        for i, project in enumerate(projects):
            if progress:
                progress(i, len(projects), f"Packing {project.label}")
            try:
                zipped = zip_project(project, tmp)
                staged = stage / Path(zipped).name
                if staged.exists():
                    staged.unlink()
                shutil.copy2(zipped, staged)
                proc = _run(["kdeconnect-cli", "-d", device_id, "--share", str(staged)], timeout=60)
                if proc.returncode != 0:
                    raise TransferError((proc.stderr or proc.stdout).strip()[-200:]
                                        or "kdeconnect-cli failed")
                res.sent.append(str(project.path))
            except (TransferError, OSError, subprocess.SubprocessError) as exc:
                res.failed.append((str(project.path), str(exc)))
    finally:
        shutil.rmtree(tmp, ignore_errors=True)
    if progress:
        progress(len(projects), len(projects), "Queued in KDE Connect")
    return res


def send_projects_folder(dest: str, projects: Iterable[Project],
                         progress: ProgressFn | None = None) -> Result:
    """Copy complete projects into a local folder (Syncthing/MTP/manual sync)."""
    projects = list(projects)
    res: Result = Result([], [])
    out = Path(dest).expanduser()
    out.mkdir(parents=True, exist_ok=True)
    for i, project in enumerate(projects):
        if progress:
            progress(i, len(projects), f"Copying project {project.label}")
        try:
            target = out / project.label
            shutil.copytree(project.path, target, dirs_exist_ok=True)
            res.sent.append(str(project.path))
        except (OSError, shutil.Error) as exc:
            res.failed.append((str(project.path), str(exc)))
    if progress:
        progress(len(projects), len(projects), "Done")
    return res


def send_projects(method: str, target: str, projects: Iterable[Project], *,
                  remote_dir: str = "/sdcard/Movies/WallpaperEngine",
                  progress: ProgressFn | None = None) -> Result:
    if method == "adb":
        if not have_adb():
            raise TransferError("adb is not installed (package: android-tools / adb)")
        return send_projects_adb(target, projects, remote_dir, progress)
    if method == "kdeconnect":
        if not have_kdeconnect():
            raise TransferError("kdeconnect-cli is not installed")
        return send_projects_kdeconnect(target, projects, progress)
    if method == "folder":
        return send_projects_folder(target, projects, progress)
    raise TransferError(f"unknown method: {method}")


def _shq(s: str) -> str:
    return "'" + s.replace("'", "'\\''") + "'"


def send(method: str, target: str, files: Iterable[str], *, convert: bool = False,
         remote_dir: str = "/sdcard/Movies/WallpaperEngine",
         progress: ProgressFn | None = None) -> Result:
    """Normal sending promotes project members to their complete, unmodified project."""
    projects = []
    loose = []
    result = Result([], [])
    seen = set()
    for raw in files:
        try:
            project = read_project(raw)
            if project is not None:
                identity = str(project.path)
                if identity not in seen:
                    projects.append(project); seen.add(identity)
            else:
                path = Path(raw).expanduser()
                if not path.is_file():
                    raise TransferError("file or project folder is missing")
                identity = str(path.resolve())
                if identity not in seen:
                    loose.append(str(path)); seen.add(identity)
        except (OSError, TransferError) as error:
            result.failed.append((str(raw), str(error)))
    if projects:
        completed = send_projects(method, target, projects, remote_dir=remote_dir, progress=progress)
        result.sent.extend(completed.sent); result.failed.extend(completed.failed)

    if loose:
        if method == "adb":
            if not have_adb(): raise TransferError("adb is not installed")
            completed = send_adb(target, loose, remote_dir, convert, progress)
        elif method == "kdeconnect":
            if not have_kdeconnect(): raise TransferError("kdeconnect-cli is not installed")
            completed = send_kdeconnect(target, loose, convert, progress)
        elif method == "folder":
            completed = send_folder(target, loose, convert, progress)
        else: raise TransferError(f"unknown method: {method}")
        result.sent.extend(completed.sent); result.failed.extend(completed.failed)
    return result


def pack_mobile_project(project: Project, destination: Path) -> Path:
    """Store every original project file in a PKGM0020 container, without conversion.

    Format: length-prefixed magic, entry count, UTF-8 paths, relative offsets and
    lengths (little-endian uint32), followed by unchanged file bytes.
    Container compatibility does not convert desktop-only scene features.
    """
    import struct
    entries = []
    offset = 0
    for relative in project.files:
        name = relative.as_posix().encode("utf-8")
        size = (project.path / relative).stat().st_size
        if not 0 < len(name) <= 255 or size > 0x7fffffff or offset + size > 0x7fffffff:
            raise TransferError("project exceeds MPKG path/size limits; files were not truncated")
        entries.append((relative, name, offset, size))
        offset += size
    if destination.resolve().is_relative_to(project.path.resolve()):
        raise TransferError("package output must be outside the source project")
    destination.parent.mkdir(parents=True, exist_ok=True)
    with destination.open("wb") as output:
        output.write(struct.pack("<I8sI", 8, b"PKGM0020", len(entries)))
        for _, name, offset, size in entries:
            output.write(struct.pack("<I", len(name))); output.write(name)
            output.write(struct.pack("<II", offset, size))
        for relative, _, _, size in entries:
            source = project.path / relative
            with source.open("rb") as incoming:
                shutil.copyfileobj(incoming, output, 256 * 1024)
            if source.stat().st_size != size:
                raise TransferError("project changed during packaging; retry once editing has finished")
    return destination


class PairingCode:
    def __init__(self, value: str, now: float):
        self.value = value
        self.expires = now + 300
        self.used = False
        self.failures: dict[str, list[float]] = {}

    def approve(self, address: str, supplied: object, version: object, previous: str, now: float) -> bool:
        import secrets

        valid_pin = isinstance(supplied, str) and re.fullmatch(r"[0-9]{4}", supplied) is not None
        if valid_pin and version == 4 and previous and secrets.compare_digest(supplied, previous):
            return True

        self.failures = {
            peer: recent for peer, times in self.failures.items()
            if (recent := [attempt for attempt in times if now - attempt < 60])
        }
        attempts = self.failures.get(address, [])
        if len(attempts) >= 5:
            return False
        if (valid_pin and version == 4 and not self.used and now < self.expires
                and secrets.compare_digest(supplied, self.value)):
            self.used = True
            return True
        self.failures[address] = attempts + [now]
        return False


class LanProjectServer:
    """Desktop companion for the existing Android pairing protocol.

    Requires the already-installed OpenSSL executable for RSA-OAEP/AES-CBC.
    No account login, custom phone server, or modification of source projects.
    `auto` sends a full ZIP to Paworama and MPKG to the original Android app.
    Pairing keys remain in a private local state directory for reconnection.
    """
    def __init__(self, *, host: str = "0.0.0.0", port: int = 7889,
                 pin: str | None = None, name: str = "Paworama Desktop",
                 state_dir: Path | None = None, package_format: str = "auto"):
        import secrets
        import socket
        import os
        import uuid
        import threading
        import time
        if not shutil.which("openssl"):
            raise TransferError("LAN pairing needs the openssl executable")
        self.pin = pin or f"{secrets.randbelow(10000):04d}"
        if not re.fullmatch(r"[0-9]{4}", self.pin):
            raise TransferError("pairing PIN must contain four digits")
        self._pairing = PairingCode(self.pin, time.monotonic())
        if package_format not in {"auto", "mpkg", "zip"}:
            raise TransferError("unknown project package format")
        self.package_format = package_format
        self.host = host
        self.name = name.replace(":", "-")[:24]
        self.state_dir = Path(state_dir or Path.home() / ".local/share/pawllpaper/phone-pairings").expanduser()
        self.state_dir.mkdir(parents=True, exist_ok=True, mode=0o700)
        os.chmod(self.state_dir, 0o700)
        identity = self.state_dir / "server-id"
        if not identity.exists():
            identity.write_text(str(uuid.uuid4()).upper(), encoding="ascii")
        self.guid = identity.read_text(encoding="ascii").strip()
        self._stop = threading.Event()
        self._connection = None
        self._listener = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        try:
            self._listener.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
            self._listener.bind((host, port)); self._listener.listen(2); self._listener.settimeout(1)
            self.port = self._listener.getsockname()[1]
        except BaseException:
            self._listener.close(); raise
        self._advertiser = threading.Thread(target=self._advertise, name="wallpaper-discovery", daemon=True)
        self._advertiser.start()

    def close(self):
        self._stop.set()
        for connection in (self._connection, self._listener):
            if connection is not None:
                try: connection.close()
                except OSError: pass
        self._advertiser.join(timeout=2)

    def __enter__(self): return self
    def __exit__(self, *_): self.close()

    def _advertise(self):
        import socket
        import struct
        message = f"WallpaperEngine/Ping:{self.port:05d}:{self.name}:4:{self.guid}".encode("utf-8")
        addresses = []

        try:
            import fcntl
            with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as probe:
                for _, interface in socket.if_nameindex():
                    request = struct.pack("256s", interface.encode()[:15])
                    flags = struct.unpack_from("H", fcntl.ioctl(probe, 0x8913, request), 16)[0]
                    if flags & 1 and flags & 0x1000 and not flags & 8:
                        addresses.append(socket.inet_ntoa(fcntl.ioctl(probe, 0x8915, request)[20:24]))
        except (ImportError, OSError): pass
        while not self._stop.is_set():
            for address in addresses or ["0.0.0.0"]:
                try:
                    with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as sender:
                        sender.setsockopt(socket.IPPROTO_IP, socket.IP_MULTICAST_TTL, 1)
                        sender.setsockopt(socket.IPPROTO_IP, socket.IP_MULTICAST_IF, socket.inet_aton(address))
                        sender.sendto(message, ("239.100.0.1", 7884))
                except OSError: pass
            self._stop.wait(2)

    @staticmethod
    def _crypto(arguments: list[str], data: bytes = b"") -> bytes:
        proc = subprocess.run(["openssl", *arguments], input=data, capture_output=True, timeout=30)
        if proc.returncode:
            raise TransferError("pairing encryption failed")
        return proc.stdout

    @staticmethod
    def _read_frame(connection, maximum: int = 4096) -> bytes:
        import struct
        def read(size):
            result = bytearray()
            while len(result) < size:
                part = connection.recv(size - len(result))
                if not part: raise TransferError("phone disconnected during pairing")
                result.extend(part)
            return bytes(result)
        length = struct.unpack("<I", read(4))[0]
        if not 0 < length <= maximum: raise TransferError("invalid phone frame length")
        return read(length)

    @staticmethod
    def _write_frame(connection, data: bytes):
        import struct
        connection.sendall(struct.pack("<I", len(data)) + data)

    def _authenticate(self, connection, temporary: Path, address: str):
        import hashlib
        import time
        import os
        fresh = temporary / "announced.pem"
        self._crypto(["genpkey", "-algorithm", "RSA", "-pkeyopt", "rsa_keygen_bits:2048", "-out", str(fresh)])
        os.chmod(fresh, 0o600)
        modulus = self._crypto(["rsa", "-in", str(fresh), "-noout", "-modulus"]).decode().strip().split("=", 1)[1]
        self._write_frame(connection, bytes.fromhex("010001"))
        self._write_frame(connection, bytes.fromhex(modulus))
        def decrypt(key, value):
            return self._crypto(["pkeyutl", "-decrypt", "-inkey", str(key), "-pkeyopt", "rsa_padding_mode:oaep", "-pkeyopt", "rsa_oaep_md:sha1"], value)
        identity = decrypt(fresh, self._read_frame(connection)).decode("utf-8")
        if not re.fullmatch(r"[a-zA-Z0-9-]{8,64}", identity): raise TransferError("invalid phone identity")
        key_id = hashlib.sha256(identity.encode()).hexdigest()
        saved_key = self.state_dir / (key_id + ".pem")
        saved_info = self.state_dir / (key_id + ".json")
        iv_packet = self._read_frame(connection); aes_packet = self._read_frame(connection)
        key = saved_key if saved_key.is_file() else fresh
        try:
            iv, aes = decrypt(key, iv_packet), decrypt(key, aes_packet)
        except TransferError:

            key = fresh; iv, aes = decrypt(key, iv_packet), decrypt(key, aes_packet)
        if len(iv) != 16 or len(aes) != 32: raise TransferError("invalid session secret")
        def crypt(data, decrypting=False):
            return self._crypto(["enc", "-aes-256-cbc", *( ["-d"] if decrypting else [] ), "-K", aes.hex(), "-iv", iv.hex()], data)
        request = json.loads(crypt(self._read_frame(connection), True))
        if not isinstance(request, dict):
            raise TransferError("invalid phone authentication message")
        previous_pin = ""
        if key == saved_key and saved_info.exists():
            previous_pin = str(json.loads(saved_info.read_text()).get("pin", ""))
        supplied = request.get("pin", "")
        valid = self._pairing.approve(address, supplied, request.get("version"), previous_pin, time.monotonic())
        response = {"status": "AuthOK" if valid else "AuthFailed"}
        if not valid:
            self._write_frame(connection, crypt(json.dumps(response).encode()))
            raise TransferError("Pairing code rejected. New codes expire after five minutes and can be used once. After repeated attempts, wait one minute.")
        if key == fresh:
            staged = self.state_dir / (key_id + ".pem.part")
            shutil.copyfile(fresh, staged); os.chmod(staged, 0o600); staged.replace(saved_key)
        staged_info = self.state_dir / (key_id + ".json.part")
        with staged_info.open("w", encoding="utf-8") as output:
            os.chmod(staged_info, 0o600)
            json.dump({"pin": supplied, "name": str(request.get("name", "Phone"))[:64]}, output)
        staged_info.replace(saved_info)
        self._write_frame(connection, crypt(json.dumps(response).encode()))
        return crypt, request

    def serve(self, projects: Iterable[Project], *, once: bool = True,
              progress: ProgressFn | None = None, timeout: float = 300) -> Result:
        """Pair with a phone, then send all files in each project using its native protocol."""
        import socket
        import tempfile
        import time
        import hashlib
        projects = list(projects)
        if not projects: raise TransferError("no projects selected")
        deadline = time.monotonic() + timeout
        result = Result([], [])
        while not self._stop.is_set():
            if time.monotonic() > deadline: raise TransferError("timed out waiting for phone pairing")
            try: connection, peer = self._listener.accept()
            except socket.timeout: continue
            except OSError:
                if self._stop.is_set(): break
                raise
            self._connection = connection
            with connection, tempfile.TemporaryDirectory(prefix="wallpaper-lan-") as temporary:
                connection.settimeout(120)
                try:
                    crypt, client = self._authenticate(connection, Path(temporary), peer[0])
                except (TransferError, OSError, ValueError, UnicodeError) as error:
                    if progress: progress(0, len(projects), str(error))
                    self._connection = None
                    continue
                connection.settimeout(30)
                package_format = self.package_format
                if package_format == "auto":
                    app_version = str(client.get("appVersion", "")).lower()
                    package_format = "zip" if app_version.startswith(("paworama", "pawllpaper")) else "mpkg"
                try:
                    for index, project in enumerate(projects):
                        if progress: progress(index, len(projects), f"Sending complete project {project.label}")
                        artifact = Path(zip_project(project, Path(temporary))) if package_format == "zip" else pack_mobile_project(project, Path(temporary) / "project.mpkg")
                        size = artifact.stat().st_size
                        with artifact.open("rb") as source:
                            digest = hashlib.file_digest(source, "sha256").hexdigest()
                        name = digest[:32] + (".zip" if package_format == "zip" else ".mpkg")
                        def command(value): self._write_frame(connection, crypt(json.dumps(value, ensure_ascii=False).encode("utf-8")))
                        for event in ("beginUpload", "transmissionStart"):
                            command({"command": event, "title": project.title[:500], "file": name, "size": size})
                        with artifact.open("rb") as source:
                            sent = 0
                            while block := source.read(256 * 1024):
                                if self._stop.is_set(): raise TransferError("transfer cancelled")
                                command({"command": "transmissionContinue", "size": len(block)})
                                self._write_frame(connection, crypt(block)); sent += len(block)
                                if progress: progress(index, len(projects), f"{project.label}: {sent}/{size} bytes")
                        result.sent.append(str(project.path))

                    connection.settimeout(5)
                    try: connection.recv(256)
                    except socket.timeout: pass
                except (TransferError, OSError, subprocess.SubprocessError) as error:
                    for project in projects[len(result.sent):]: result.failed.append((str(project.path), str(error)))
                finally: self._connection = None
            if progress: progress(len(projects), len(projects), "Transfer finished")
            if once: return result
            deadline = time.monotonic() + timeout
            result = Result([], [])
        return result


def serve_projects(paths: Iterable[str], *, host: str = "0.0.0.0", port: int = 7889,
                   pin: str | None = None, once: bool = True, package_format: str = "auto",
                   progress: ProgressFn | None = None) -> Result:
    """Code API: advertise desktop, show PIN through progress, pair and send whole projects."""
    projects, problems = read_projects(paths)
    if problems: return Result([], problems)
    if not projects: raise TransferError("no projects selected")
    with LanProjectServer(host=host, port=port, pin=pin, package_format=package_format) as server:
        if progress: progress(0, len(projects), f"Pairing PIN: {server.pin} — port {server.port}. Valid for one new pairing within five minutes.")
        return server.serve(projects, once=once, progress=progress)


def _main() -> int:
    ap = argparse.ArgumentParser(description="Send wallpapers to an Android phone")
    sub = ap.add_subparsers(dest="cmd", required=True)
    sub.add_parser("devices", help="list adb / KDE Connect devices")
    p = sub.add_parser("send")
    p.add_argument("--method", choices=("adb", "kdeconnect", "folder"), required=True)
    p.add_argument("--device", default="", help="adb serial / kdeconnect id / folder path")
    p.add_argument("--remote-dir", default="/sdcard/Movies/WallpaperEngine")
    p.add_argument("--convert", action="store_true", help="re-encode odd formats to mp4")
    p.add_argument("files", nargs="+")
    pp = sub.add_parser("send-project", help="send whole Wallpaper Engine project folders")
    pp.add_argument("--method", choices=("adb", "kdeconnect", "folder"), required=True)
    pp.add_argument("--device", default="", help="adb serial / kdeconnect id / folder path")
    pp.add_argument("--remote-dir", default="/sdcard/Movies/WallpaperEngine")
    pp.add_argument("projects", nargs="+", help="project folders containing project.json")
    lan = sub.add_parser("serve", help="pair with either Android app and send complete projects over LAN")
    lan.add_argument("projects", nargs="+", help="project folders or files inside projects")
    lan.add_argument("--host", default="0.0.0.0")
    lan.add_argument("--port", type=int, default=7889)
    lan.add_argument("--pin", help="optional four-digit pairing code; generated by default")
    lan.add_argument("--format", choices=("auto", "zip", "mpkg"), default="auto")
    lan.add_argument("--stay-open", action="store_true", help="allow another phone session after sending")
    a = ap.parse_args()

    if a.cmd == "serve":
        try:
            result = serve_projects(a.projects, host=a.host, port=a.port, pin=a.pin,
                once=not a.stay_open, package_format=a.format, progress=lambda i, n, m: print(f"[{i}/{n}] {m}", flush=True))
            for path, why in result.failed: print(f"FAILED {path}: {why}", file=sys.stderr)
            return 0 if result.ok else 1
        except (TransferError, OSError) as error:
            print(f"Transfer failed: {error}", file=sys.stderr); return 1
        except KeyboardInterrupt:
            print("Transfer stopped", file=sys.stderr); return 130

    if a.cmd == "devices":
        devs = list_devices()
        if not devs:
            print("no devices found")
            return 1
        for d in devs:
            print(f"{d.method:11} {d.ident:24} {d.label}")
        return 0

    if a.cmd == "send-project":
        target = a.device
        if not target and a.method != "folder":
            cands = [d for d in list_devices() if d.method == a.method and d.usable]
            if len(cands) != 1:
                print("pass --device (found %d candidate(s))" % len(cands), file=sys.stderr)
                return 2
            target = cands[0].ident
        if a.method == "folder" and not target:
            print("--device must be a folder path for --method folder", file=sys.stderr)
            return 2
        projects, problems = read_projects(a.projects)
        for path, why in problems:
            print(f"SKIP {path}: {why}", file=sys.stderr)
        if not projects:
            print("no project folders found", file=sys.stderr)
            return 2
        res = send_projects(a.method, target, projects, remote_dir=a.remote_dir,
                            progress=lambda i, n, m: print(f"[{i}/{n}] {m}"))
        for path, why in res.failed:
            print(f"FAILED {path}: {why}", file=sys.stderr)
        print(f"projects sent {len(res.sent)}, failed {len(res.failed)}")
        return 0 if res.ok else 1

    target = a.device
    if not target and a.method != "folder":
        cands = [d for d in list_devices() if d.method == a.method and d.usable]
        if len(cands) != 1:
            print("pass --device (found %d candidate(s))" % len(cands), file=sys.stderr)
            return 2
        target = cands[0].ident
    if a.method == "folder" and not target:
        print("--device must be a folder path for --method folder", file=sys.stderr)
        return 2

    res = send(a.method, target, a.files, convert=a.convert, remote_dir=a.remote_dir,
               progress=lambda i, n, m: print(f"[{i}/{n}] {m}"))
    for path, why in res.failed:
        print(f"FAILED {path}: {why}", file=sys.stderr)
    print(f"sent {len(res.sent)}, failed {len(res.failed)}")
    return 0 if res.ok else 1


if __name__ == "__main__":
    sys.exit(_main())
