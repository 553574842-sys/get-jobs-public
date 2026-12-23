"""Build an Apple Silicon .app ZIP without changing the Windows release.

Python's archive APIs preserve the Mac executable modes and framework symlinks
even when this script runs on Windows. Native launch/signing still needs a Mac.
"""
import argparse
import hashlib
import json
import os
from pathlib import Path
import plistlib
import re
import shutil
import sqlite3
import stat
import struct
import subprocess
import sys
import tarfile
import tempfile
import urllib.request
import zipfile

ROOT = Path(__file__).resolve().parent.parent
DESKTOP = ROOT / "desktop"
CACHE = ROOT / "build" / "mac-downloads"
OUTPUT = DESKTOP / "release" / "mac-arm64-candidate"
VERSION = json.loads((DESKTOP / "package.json").read_text("utf-8"))["version"]
ELECTRON = json.loads((DESKTOP / "package.json").read_text("utf-8"))["devDependencies"]["electron"]
NODE = "24.12.0"
JAVA = "21.0.12.1+1"
BROWSER = json.loads((DESKTOP / "mac-browser.json").read_text("utf-8"))
# Node v24.12.0/BUILDING.md and its ARM64 Mach-O load command require 13.5.
MINIMUM_MACOS = "13.5"
DICTIONARIES = {"boss_option", "liepin_option", "job51_option", "zhilian_option", "boss_industry"}


def request(url):
    return urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": "GetJobs-build"}), timeout=90)


def download(url, checksum, filename=None):
    CACHE.mkdir(parents=True, exist_ok=True)
    destination = CACHE / (filename or url.rsplit("/", 1)[-1])
    if destination.exists():
        with destination.open("rb") as source:
            if hashlib.file_digest(source, "sha256").hexdigest() == checksum:
                return destination
    print(f"Downloading {destination.name}", flush=True)
    partial = destination.with_suffix(destination.suffix + ".part")
    with request(url) as source, partial.open("wb") as target:
        shutil.copyfileobj(source, target)
    with partial.open("rb") as source:
        if hashlib.file_digest(source, "sha256").hexdigest() != checksum:
            raise ValueError(f"Checksum mismatch: {destination.name}")
    partial.replace(destination)
    return destination


def run(arguments, cwd=ROOT, env=None):
    subprocess.run([str(item) for item in arguments], cwd=cwd, env=env, check=True)


def build_sources():
    node = shutil.which("node")
    if not node:
        raise RuntimeError("Install Node.js 24 and the frontend/desktop dependencies first.")
    run([node, "--test", "desktop/runtime.test.cjs", "desktop/sign-mac.test.mjs"])
    run([sys.executable, "-m", "unittest", "discover", "-s", "desktop", "-p", "test_mac_release.py"])
    run([node, "node_modules/next/dist/bin/next", "build"], ROOT / "front", {**os.environ, "NEXT_PUBLIC_API_BASE": ""})
    run([node, "scripts/copy-dist.mjs"], ROOT / "front")
    if sys.platform == "win32":
        run(["cmd.exe", "/d", "/c", "gradlew.bat test bootJar installPatchrightDriver"])
    else:
        run(["sh", ROOT / "gradlew", "test", "bootJar", "installPatchrightDriver"])


def payload_paths(payload=None):
    backend = Path(payload).resolve() / "getjobs.jar" if payload else ROOT / "build" / "libs" / f"get_jobs-{VERSION}.jar"
    ui = Path(payload).resolve() / "ui" if payload else ROOT / "src/main/resources/dist"
    if not backend.is_file() or not (ui / "index.html").is_file():
        raise ValueError("Backend JAR or exported UI is missing from the build payload")
    # Reused artifacts must contain exactly the UI compiled into their backend.
    with zipfile.ZipFile(backend) as archive:
        for file in ui.rglob("*"):
            if file.is_file() and archive.read("BOOT-INF/classes/dist/" + file.relative_to(ui).as_posix()) != file.read_bytes():
                raise ValueError("Backend JAR and exported UI do not match")
    return backend, ui


def create_template(destination):
    source_file = DESKTOP / "getjobs.db.template"
    source = sqlite3.connect(source_file.as_uri() + "?mode=ro", uri=True)
    target = sqlite3.connect(destination)
    try:
        tables = source.execute("SELECT name,sql FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%' AND sql IS NOT NULL").fetchall()
        for name, sql in tables:
            if name == "boss_config":
                sql = re.sub(r"(\benable_ai\s+INTEGER\s+DEFAULT\s+)1\b", r"\g<1>0", sql, flags=re.IGNORECASE)
            target.execute(sql)
            if name in DICTIONARIES:
                rows = source.execute(f'SELECT * FROM "{name}"').fetchall()
                if rows:
                    target.executemany(f'INSERT INTO "{name}" VALUES ({",".join("?" for _ in rows[0])})', rows)
        for (sql,) in source.execute("SELECT sql FROM sqlite_master WHERE type='index' AND sql IS NOT NULL"):
            target.execute(sql)
        target.commit()
        if str(next(row[4] for row in target.execute("PRAGMA table_info(boss_config)") if row[1] == "enable_ai")) != "0":
            raise ValueError("Fresh installs must work without an AI API key")
        for name, _ in tables:
            if name not in DICTIONARIES and target.execute(f'SELECT COUNT(*) FROM "{name}"').fetchone()[0]:
                raise ValueError(f"Private records in template: {name}")
    finally:
        source.close()
        target.close()


def add_bytes(archive, name, data, mode=stat.S_IFREG | 0o644):
    item = zipfile.ZipInfo(name)
    item.create_system = 3
    item.external_attr = mode << 16
    item.compress_type = zipfile.ZIP_DEFLATED
    archive.writestr(item, data)


def add_runtime(archive, source, prefix):
    with tarfile.open(source, "r:gz") as runtime:
        for member in runtime:
            if "/Contents/Home/" not in member.name:
                continue
            relative = member.name.split("/Contents/Home/", 1)[1]
            if not relative or member.isdir():
                continue
            if member.issym():
                add_bytes(archive, prefix + relative, member.linkname.encode(), stat.S_IFLNK | 0o777)
            elif member.isfile() or member.islnk():
                with runtime.extractfile(member) as stream:
                    add_bytes(archive, prefix + relative, stream.read(), stat.S_IFREG | member.mode)


def is_arm64(data):
    if data[:4] == b"\xcf\xfa\xed\xfe":
        return struct.unpack_from("<I", data, 4)[0] == 0x0100000C
    if data[:4] in (b"\xca\xfe\xba\xbe", b"\xca\xfe\xba\xbf"):
        stride = 20 if data[3] == 0xBE else 32
        return any(struct.unpack_from(">I", data, 8 + index * stride)[0] == 0x0100000C
                   for index in range(struct.unpack_from(">I", data, 4)[0]))
    return False


def verify(destination):
    prefix = "GetJobs.app/Contents/"
    with zipfile.ZipFile(destination) as archive:
        if archive.testzip():
            raise ValueError("Archive CRC verification failed")
        names = archive.namelist()
        if len(names) != len(set(names)):
            raise ValueError("Duplicate archive entries")
        for relative in ["MacOS/GetJobs", "Resources/backend/runtime/bin/java", "Resources/backend/node",
                         "Resources/backend/browser/Google Chrome for Testing.app/Contents/MacOS/Google Chrome for Testing"]:
            entry = archive.getinfo(prefix + relative)
            if not (entry.external_attr >> 16) & 0o111 or not is_arm64(archive.read(entry)):
                raise ValueError(f"ARM64 executable missing or not executable: {relative}")
        links = [item for item in archive.infolist() if stat.S_ISLNK(item.external_attr >> 16)]
        if not any("Electron Framework.framework/" in item.filename for item in links):
            raise ValueError("Electron framework symlinks were lost")
        # Resolve every relative framework/runtime symlink inside the ZIP.
        import posixpath
        entries = {item.filename.rstrip("/"): item for item in archive.infolist()}

        def resolve(name, seen=()):
            name = posixpath.normpath(name)
            if not name.startswith("GetJobs.app/") or name in seen or len(seen) > 40:
                raise ValueError(f"Escaping or cyclic symlink: {name}")
            parts = name.split("/")
            for index in range(1, len(parts) + 1):
                candidate = "/".join(parts[:index])
                entry = entries.get(candidate)
                if entry and stat.S_ISLNK(entry.external_attr >> 16):
                    target = archive.read(entry).decode()
                    return resolve(posixpath.join(posixpath.dirname(candidate), target, *parts[index:]), (*seen, name))
            return name

        for item in links:
            target = archive.read(item).decode()
            resolved = resolve(posixpath.join(posixpath.dirname(item.filename), target))
            if not any(name.rstrip("/") == resolved or name.startswith(resolved + "/") for name in names):
                raise ValueError(f"Broken or escaping symlink: {item.filename}")
        info = plistlib.loads(archive.read(prefix + "Info.plist"))
        if info["CFBundleExecutable"] != "GetJobs" or info["CFBundleIdentifier"] != "com.getjobs.desktop":
            raise ValueError("Incorrect app identity")
        if tuple(map(int, info["LSMinimumSystemVersion"].split("."))) < (13, 5):
            raise ValueError("App minimum macOS version is below the bundled Node requirement")
        icon = archive.read(prefix + "Resources/app-icon.icns")
        if icon[:4] != b"icns" or struct.unpack_from(">I", icon, 4)[0] != len(icon):
            raise ValueError("Invalid Mac icon")
        if any("GetJobs.local.json" in name or "/cookies/" in name or "/browser-data/" in name or name.endswith("/node.exe") for name in names):
            raise ValueError("Unexpected local data or Windows runtime in Mac package")
        print(f"Verified: ARM64 Electron/Java/Node/browser, executable permissions, {len(links)} symlinks, app identity, icon and ZIP CRC.", flush=True)
        return info.get("LSMinimumSystemVersion")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--skip-build", action="store_true", help="Reuse already built UI, JAR and Patchright driver")
    parser.add_argument("--payload", type=Path, help="With --skip-build, reuse a tested directory containing getjobs.jar and ui/")
    args = parser.parse_args()
    if args.payload and not args.skip_build:
        parser.error("--payload requires --skip-build")
    if not args.skip_build:
        build_sources()
    backend_jar, ui_directory = payload_paths(args.payload)
    node = shutil.which("node")
    if not node:
        raise RuntimeError("Node.js is required to render the app icon")
    CACHE.mkdir(parents=True, exist_ok=True)
    OUTPUT.mkdir(parents=True, exist_ok=True)
    staging = Path(tempfile.mkdtemp(prefix="mac-arm64-", dir=ROOT / "build"))
    resources = staging / "resources"
    backend = resources / "backend"
    backend.mkdir(parents=True)
    run([node, "--input-type=module", "-e", "import { createMacIcon } from './desktop/create-icon.mjs'; await createMacIcon(process.argv[1])", resources])
    create_template(backend / "getjobs.db.template")
    shutil.copy2(backend_jar, backend / "getjobs.jar")
    shutil.copytree(ROOT / "build" / "patchright-driver" / "package", backend / "patchright-driver" / "package")
    driver = json.loads((backend / "patchright-driver" / "package" / "browsers.json").read_text("utf-8"))
    chromium = next(item for item in driver["browsers"] if item["name"] == "chromium")
    if chromium["revision"] != BROWSER["playwrightRevision"] or chromium["browserVersion"] != BROWSER["version"]:
        raise ValueError("Bundled browser and automation driver versions differ")
    shutil.copytree(ui_directory, resources / "ui")
    app = resources / "app"
    app.mkdir()
    for name in ["package.json", "main.cjs", "runtime.cjs", "workspace.cjs", "research.cjs", "loading.html"]:
        shutil.copy2(DESKTOP / name, app / name)
    shutil.copy2(ROOT / "front" / "public" / "logo.svg", app / "logo.svg")
    shutil.copy2(ROOT / "LICENSE", resources / "LICENSE.getjobs.txt")

    base = f"https://github.com/electron/electron/releases/download/v{ELECTRON}/"
    # Pinned from Electron's official SHASUMS256.txt, so cached builds work offline.
    if ELECTRON != "44.9.0":
        raise ValueError("Update the pinned Mac Electron SHA-256 when changing Electron version")
    electron_hash = "12d873a5ae98a6598e730402e9278c5d132e97ea1a4405a7713bec2a3e83921f"
    electron_name = f"electron-v{ELECTRON}-darwin-arm64.zip"
    electron = download(base + electron_name, electron_hash)
    java = download("https://github.com/adoptium/temurin21-binaries/releases/download/jdk-21.0.12.1%2B1/OpenJDK21U-jre_aarch64_mac_hotspot_21.0.12.1_1.tar.gz", "dec50fc6f9fcd4fe3ae8cabf5a5fa68f6afc48841f7698e468e9aa5d54beed84")
    node_archive = download(f"https://nodejs.org/dist/v{NODE}/node-v{NODE}-darwin-arm64.tar.gz", "319f221adc5e44ff0ed57e8a441b2284f02b8dc6fc87b8eb92a6a93643fd8080")
    browser_archive = download(BROWSER["url"], BROWSER["sha256"], BROWSER["archive"])
    destination = OUTPUT / "GetJobs-macOS-arm64-unsigned.zip"
    partial = destination.with_suffix(".zip.part")
    prefix = "GetJobs.app/Contents/Resources/"
    metadata = {"version": VERSION, "architecture": "arm64", "electron": ELECTRON, "java": JAVA, "node": NODE,
        "browser": BROWSER["version"], "browserBundled": True, "minimumMacOS": MINIMUM_MACOS,
        "validation": "archive-and-runtime-structure-only", "macOSLaunchTested": False, "signed": False,
        "notarized": False, "distributionReady": False}
    with (backend / "getjobs.jar").open("rb") as source:
        metadata["backendSha256"] = hashlib.file_digest(source, "sha256").hexdigest()
    with zipfile.ZipFile(backend / "getjobs.jar") as source:
        metadata["linkedInIncluded"] = "BOOT-INF/classes/com/getjobs/worker/linkedin/LinkedInJobService.class" in source.namelist() and (ui_directory / "linkedin.html").is_file()
    with zipfile.ZipFile(partial, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=6) as archive:
        with zipfile.ZipFile(electron) as source:
            for item in source.infolist():
                if item.filename in ["LICENSE", "LICENSES.chromium.html"]:
                    add_bytes(archive, prefix + "licenses/electron/" + item.filename, source.read(item))
                if not item.filename.startswith("Electron.app/"):
                    continue
                # The original top-level signature no longer covers the renamed app.
                if item.filename.startswith("Electron.app/Contents/_CodeSignature/") or item.filename.endswith("/default_app.asar"):
                    continue
                data = source.read(item)
                if item.filename == "Electron.app/Contents/Info.plist":
                    info = plistlib.loads(data)
                    info.update(CFBundleDisplayName="GetJobs", CFBundleName="GetJobs", CFBundleIdentifier="com.getjobs.desktop",
                                CFBundleExecutable="GetJobs", CFBundleIconFile="app-icon.icns", CFBundleShortVersionString=VERSION, CFBundleVersion=VERSION)
                    info["LSMinimumSystemVersion"] = max(info.get("LSMinimumSystemVersion", "0"), MINIMUM_MACOS,
                                                         key=lambda value: tuple(map(int, value.split("."))))
                    data = plistlib.dumps(info)
                item.filename = item.filename.replace("Electron.app/", "GetJobs.app/", 1)
                if item.filename == "GetJobs.app/Contents/MacOS/Electron":
                    item.filename = "GetJobs.app/Contents/MacOS/GetJobs"
                archive.writestr(item, data)
        with zipfile.ZipFile(browser_archive) as source:
            for item in source.infolist():
                if not item.filename.startswith("chrome-mac-arm64/"):
                    raise ValueError("Unexpected browser archive layout")
                data = source.read(item)
                item.filename = item.filename.replace("chrome-mac-arm64/", prefix + "backend/browser/", 1)
                archive.writestr(item, data)
        for file in resources.rglob("*"):
            if file.is_file():
                add_bytes(archive, prefix + file.relative_to(resources).as_posix(), file.read_bytes())
        add_runtime(archive, java, prefix + "backend/runtime/")
        with tarfile.open(node_archive, "r:gz") as source:
            for relative, output, mode in [("bin/node", "backend/node", 0o755), ("LICENSE", "licenses/Node-LICENSE.txt", 0o644)]:
                with source.extractfile(f"node-v{NODE}-darwin-arm64/{relative}") as stream:
                    add_bytes(archive, prefix + output, stream.read(), stat.S_IFREG | mode)
        add_bytes(archive, "使用说明-macOS.md", (DESKTOP / "README-macOS.md").read_bytes())
        add_bytes(archive, "build-info.json", json.dumps(metadata, indent=2).encode("utf-8"))
    minimum = verify(partial)
    partial.replace(destination)
    with destination.open("rb") as source:
        checksum = hashlib.file_digest(source, "sha256").hexdigest()
    (OUTPUT / "SHA256SUMS.txt").write_text(f"{checksum}  {destination.name}\n", encoding="utf-8")
    metadata.update(sha256=checksum, minimumMacOS=minimum)
    (OUTPUT / "build-info.json").write_text(json.dumps(metadata, indent=2), encoding="utf-8")
    if staging.resolve().parent != (ROOT / "build").resolve() or not staging.name.startswith("mac-arm64-"):
        raise ValueError("Refusing to remove an unexpected staging directory")
    shutil.rmtree(staging)
    print(f"Ready: {destination}\nUnsigned build; Mac launch, login and delivery still require verification.", flush=True)


if __name__ == "__main__":
    try:
        main()
    except Exception as error:
        print(f"Mac build failed: {type(error).__name__}: {error}", file=sys.stderr)
        sys.exit(1)
