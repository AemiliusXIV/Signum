#!/usr/bin/env python3
"""
Fetches or builds the Syncthing engine that Signum ships, verifiably.

    python engine/build.py windows   # built from official signed source, as "Signum sync"
    python engine/build.py android   # built from official signed source
    python engine/build.py all

Both are compiled from the official source tarball (signature checked) with
Syncthing's own build.go. Windows: only the file's labels and icon change, so
Windows' network question names "Signum sync" rather than a program the user never
installed; the code is Syncthing's, unchanged, and still credits its authors.
Android: Syncthing publishes no Android build; the NDK is used, as Syncthing-Fork does.

Trust comes only from the public keys committed in engine/keys and the
fingerprints pinned in engine/versions.json; nothing fetched at build time is
trusted by itself. Downloads go to engine/cache, results to engine/out.
"""
import hashlib
import json
import os
import platform
import re
import shutil
import subprocess
import sys
import tarfile
import urllib.request
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent
CACHE = ROOT / "cache"
OUT = ROOT / "out"
CFG = json.loads((ROOT / "versions.json").read_text())
VERSION = CFG["syncthing"]
RELEASES = f"https://github.com/syncthing/syncthing/releases/download/{VERSION}"

ANDROID_TARGETS = {
    # abi: (GOARCH, clang target prefix)
    "arm64-v8a": ("arm64", "aarch64-linux-android"),
    "x86_64": ("amd64", "x86_64-linux-android"),
    "armeabi-v7a": ("arm", "armv7a-linux-androideabi"),
}


def neutral_env(env: dict) -> dict:
    """build.go stamps the builder's user and machine name into the binary; ship neither."""
    env["BUILD_USER"] = "signum"
    env["BUILD_HOST"] = "build"
    return env


def log(msg):
    print(f"[engine] {msg}", flush=True)


def fail(msg):
    sys.exit(f"[engine] ERROR: {msg}")


def fetch(url, dest: Path) -> Path:
    if dest.exists() and dest.stat().st_size > 0:
        return dest
    dest.parent.mkdir(parents=True, exist_ok=True)
    log(f"downloading {url}")
    tmp = dest.with_suffix(dest.suffix + ".part")
    with urllib.request.urlopen(url) as r, open(tmp, "wb") as f:
        shutil.copyfileobj(r, f)
    tmp.replace(dest)
    return dest


def sha256(path: Path) -> str:
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


# ---------------------------------------------------------------- signatures

def rel(p: Path) -> str:
    # Relative, forward slashes: Git for Windows' gpg is an MSYS program and
    # misreads "C:\..." paths from a native process; Linux gpg is fine either way.
    return os.path.relpath(p, ROOT).replace("\\", "/")


def gpg(*args, **kw):
    return subprocess.run(["gpg", "--batch", "--homedir", rel(CACHE / "gnupg"), *args], cwd=ROOT, **kw)


def gnupg_home() -> Path:
    home = CACHE / "gnupg"
    if not home.exists():
        home.mkdir(parents=True)
        os.chmod(home, 0o700)
    for key in sorted((ROOT / "keys").glob("*.asc")):
        gpg("--quiet", "--import", rel(key), check=True, capture_output=True)
    return home


def verify_signature(signature: Path, signed: Path | None = None):
    """Needs a good signature from a pinned key and no bad ones. gpg exit codes alone
    aren't enough: one good signature next to an unknown key still exits non-zero."""
    gnupg_home()
    args = ["--status-fd", "1", "--verify", rel(signature)] + ([rel(signed)] if signed else [])
    status = gpg(*args, capture_output=True, encoding="utf-8", errors="replace").stdout
    pinned = {f.upper() for f in CFG["release_key_fingerprints"]}
    good = {line.split()[2].upper() for line in status.splitlines() if line.startswith("[GNUPG:] VALIDSIG")}
    if any(line.startswith(("[GNUPG:] BADSIG", "[GNUPG:] EXPSIG", "[GNUPG:] REVKEYSIG")) for line in status.splitlines()):
        fail(f"bad signature on {signature.name}")
    if not good & pinned:
        fail(f"no valid signature from a pinned Syncthing release key on {signature.name}")
    log(f"signature OK on {signature.name} ({len(good & pinned)} pinned key(s))")


def signed_checksums() -> dict[str, str]:
    asc = fetch(f"{RELEASES}/sha256sum.txt.asc", CACHE / VERSION / "sha256sum.txt.asc")
    verify_signature(asc)
    sums = {}
    for line in asc.read_text().splitlines():
        m = re.match(r"^([0-9a-f]{64})\s+\*?(\S+)$", line.strip())
        if m:
            sums[m.group(2)] = m.group(1)
    return sums


# ---------------------------------------------------------------- windows

# What Windows shows for the engine (its network question, Task Manager). Without a signature
# Windows shows the company field as the publisher, so that names us, as on the installer and Signum.exe;
# the copyright line keeps crediting Syncthing's authors.
WINDOWS_LABELS = {
    '"CompanyName":      "The Syncthing Authors"': '"CompanyName":      "AemiliusXIV"',
    '"LegalCopyright":   "The Syncthing Authors"': '"LegalCopyright":   "Syncthing, copyright The Syncthing Authors (MPL-2.0)"',
    '"FileDescription":  "Syncthing - Open Source Continuous File Synchronization"': '"FileDescription":  "Signum sync"',
    '"InternalName":     "syncthing"': '"InternalName":     "signum-sync"',
    '"OriginalFilename": "syncthing"': '"OriginalFilename": "signum-sync.exe"',
    '"ProductName":      "Syncthing"': '"ProductName":      "Signum sync (Syncthing)"',
    '"IconPath": "assets/logo.ico"': '"IconPath": "assets/signum.ico"',
}


def windows():
    tree = source_tree()
    go = go_toolchain(tree)
    # A copy with the labels changed; the verified tree stays as it came.
    work = CACHE / VERSION / "src-windows" / "syncthing"
    if not work.exists():
        log("copying source for the Windows build")
        shutil.copytree(tree, work)
    build_go = work / "build.go"
    # Patch from the verified original each time, so a label change here always takes effect.
    text = (tree / "build.go").read_text(encoding="utf-8")
    for old, new in WINDOWS_LABELS.items():
        if old not in text:
            fail(f"build.go changed upstream; can't find {old}")
        text = text.replace(old, new)
    build_go.write_text(text, encoding="utf-8")
    shutil.copy2(ROOT.parent / "desktop" / "Tempus.Desktop" / "Assets" / "app.ico", work / "assets" / "signum.ico")

    env = os.environ.copy()
    gobin = CACHE / "gobin"
    env["GOBIN"] = str(gobin)
    env["GOROOT"] = str(go.parent.parent)
    env["PATH"] = os.pathsep.join([str(gobin), str(go.parent), env["PATH"]])
    env["GOFLAGS"] = "-buildvcs=false -trimpath"
    env["CGO_ENABLED"] = "0"
    neutral_env(env)
    # The resource tool build.go calls for the file's labels and icon; Go's checksum database vouches for it.
    tool = CFG["goversioninfo"]
    log(f"installing goversioninfo {tool}")
    subprocess.run([str(go), "install", f"github.com/josephspurrier/goversioninfo/cmd/goversioninfo@{tool}"], env=env, check=True)
    for arch in CFG["windows_archs"]:
        log(f"building windows-{arch}")
        subprocess.run([str(go), "run", "build.go", "-goos", "windows", "-goarch", arch,
                        "-version", VERSION, "-no-upgrade", "build"], cwd=work, env=env, check=True)
        built = work / "syncthing.exe"
        data = built.read_bytes()
        if os.environ.get("COMPUTERNAME", "no-such-pc").encode() in data:
            fail("the built engine names this PC; BUILD_HOST didn't take")
        # build.go only warns when the labels fail; a nameless engine would bring "Syncthing" (or nothing) back.
        if "Signum sync".encode("utf-16-le") not in data:
            fail("the built engine has no Signum labels (goversioninfo didn't run)")
        dest = OUT / f"windows-{arch}"
        dest.mkdir(parents=True, exist_ok=True)
        for old in ("syncthing.exe",):
            (dest / old).unlink(missing_ok=True)
        shutil.copy2(built, dest / "signum-sync.exe")
        built.unlink()
        shutil.copy2(tree / "LICENSE", dest / "syncthing-LICENSE.txt")
        log(f"-> {dest / 'signum-sync.exe'} ({(dest / 'signum-sync.exe').stat().st_size // 1024} KB)")


def windows_official():
    """Syncthing's own signed release zip, byte for byte (no longer shipped; kept for comparison)."""
    sums = signed_checksums()
    for arch in CFG["windows_archs"]:
        name = f"syncthing-windows-{arch}-{VERSION}.zip"
        z = fetch(f"{RELEASES}/{name}", CACHE / VERSION / name)
        if sums.get(name) != sha256(z):
            fail(f"checksum mismatch for {name}")
        log(f"checksum OK on {name}")
        dest = OUT / f"windows-{arch}"
        dest.mkdir(parents=True, exist_ok=True)
        with zipfile.ZipFile(z) as zf:
            for member in zf.namelist():
                base = member.rsplit("/", 1)[-1]
                if base in ("syncthing.exe", "LICENSE.txt"):
                    target = dest / ("syncthing-LICENSE.txt" if base == "LICENSE.txt" else base)
                    target.write_bytes(zf.read(member))
        log(f"-> {dest / 'syncthing.exe'} ({(dest / 'syncthing.exe').stat().st_size // 1024} KB)")


# ---------------------------------------------------------------- android

def source_tree() -> Path:
    tarball = fetch(f"{RELEASES}/syncthing-source-{VERSION}.tar.gz", CACHE / VERSION / f"syncthing-source-{VERSION}.tar.gz")
    asc = fetch(f"{RELEASES}/syncthing-source-{VERSION}.tar.gz.asc", CACHE / VERSION / f"syncthing-source-{VERSION}.tar.gz.asc")
    verify_signature(asc, tarball)
    src = CACHE / VERSION / "src"
    if not (src / "syncthing" / "build.go").exists():
        log("unpacking source")
        shutil.rmtree(src, ignore_errors=True)
        with tarfile.open(tarball) as tf:
            tf.extractall(src, filter="data")
    tree = src / "syncthing"
    if not (tree / "build.go").exists():
        fail(f"unexpected source layout in {tarball.name}")
    return tree


def go_toolchain(tree: Path) -> Path:
    """Go from go.dev, checked against go.dev's published hash."""
    # Pinned to the Go that built Syncthing's official binaries (see `syncthing --version`),
    # so both platforms get the same compiler fixes; go.mod's minimum is the fallback.
    want = CFG.get("go")
    if not want:
        mod = (tree / "go.mod").read_text()
        m = re.search(r"^toolchain go([0-9.]+)", mod, re.M) or re.search(r"^go ([0-9.]+)", mod, re.M)
        if not m:
            fail("no Go version in go.mod")
        want = m.group(1)
    if want.count(".") == 1:
        want += ".0"
    host = {"Windows": "windows", "Linux": "linux", "Darwin": "darwin"}[platform.system()]
    arch = {"AMD64": "amd64", "x86_64": "amd64", "arm64": "arm64", "aarch64": "arm64"}[platform.machine()]
    ext = "zip" if host == "windows" else "tar.gz"
    name = f"go{want}.{host}-{arch}.{ext}"
    goroot = CACHE / f"go{want}" / "go"
    gobin = goroot / "bin" / ("go.exe" if host == "windows" else "go")
    if gobin.exists():
        return gobin

    # The compiler builds every shipped engine, so its archive is pinned here, not taken on go.dev's word alone.
    pinned = CFG.get("go_sha256", {}).get(name)
    if not pinned:
        fail(f"no pinned SHA-256 for {name}: add it to go_sha256 in versions.json (from https://go.dev/dl/)")
    with urllib.request.urlopen("https://go.dev/dl/?mode=json&include=all") as r:
        listing = json.load(r)
    expected = next((f["sha256"] for rel in listing for f in rel["files"] if f["filename"] == name), None)
    if not expected:
        fail(f"go.dev doesn't list {name}")
    if expected != pinned:
        fail(f"go.dev lists a different checksum for {name} than versions.json pins")
    archive = fetch(f"https://go.dev/dl/{name}", CACHE / name)
    if sha256(archive) != pinned:
        fail(f"checksum mismatch for {name}")
    log(f"checksum OK on {name}")
    if ext == "zip":
        with zipfile.ZipFile(archive) as zf:
            zf.extractall(goroot.parent)
    else:
        with tarfile.open(archive) as tf:
            tf.extractall(goroot.parent, filter="data")
    return gobin


def ndk_dir() -> Path:
    if os.environ.get("ANDROID_NDK_HOME"):
        return Path(os.environ["ANDROID_NDK_HOME"])
    props = ROOT.parent / "android" / "local.properties"
    sdk = None
    if props.exists():
        for line in props.read_text().splitlines():
            if line.startswith("sdk.dir="):
                sdk = Path(line.split("=", 1)[1].replace("\\:", ":").replace("\\\\", "\\"))
    sdk = sdk or (Path(os.environ["ANDROID_HOME"]) if os.environ.get("ANDROID_HOME") else None)
    if not sdk or not (sdk / "ndk").exists():
        fail("no Android NDK: set ANDROID_NDK_HOME, or point android/local.properties at an SDK with an ndk/ folder")
    return max((sdk / "ndk").iterdir(), key=lambda p: [int(x) for x in re.findall(r"\d+", p.name)])


def android():
    tree = source_tree()
    go = go_toolchain(tree)
    ndk = ndk_dir()
    host_tag = {"Windows": "windows-x86_64", "Linux": "linux-x86_64", "Darwin": "darwin-x86_64"}[platform.system()]
    clang_dir = ndk / "toolchains" / "llvm" / "prebuilt" / host_tag / "bin"
    log(f"using {go} and NDK {ndk.name}")

    env = os.environ.copy()
    # Go splits CC on spaces, and SDK paths often contain them: put the NDK's bin
    # folder on PATH and pass the compiler by name only.
    env["PATH"] = os.pathsep.join([str(go.parent), str(clang_dir), env["PATH"]])
    env["GOROOT"] = str(go.parent.parent)
    env["GOFLAGS"] = "-buildvcs=false -trimpath"
    env["CGO_ENABLED"] = "1"
    # github.com/wlynxg/anet (Android interface listing) links into Go's net package;
    # Go 1.23+ refuses that unless told otherwise. Syncthing-Fork builds the same way.
    env["EXTRA_LDFLAGS"] = "-checklinkname=0"
    neutral_env(env)
    for abi in CFG["android_abis"]:
        goarch, prefix = ANDROID_TARGETS[abi]
        cc = clang_dir / f"{prefix}{CFG['android_min_sdk']}-clang{'.cmd' if platform.system() == 'Windows' else ''}"
        if not cc.exists():
            fail(f"missing compiler {cc}")
        log(f"building {abi}")
        subprocess.run([str(go), "run", "build.go", "-goos", "android", "-goarch", goarch, "-cc", cc.name,
                        "-version", VERSION, "-no-upgrade", "build"], cwd=tree, env=env, check=True)
        built = tree / "syncthing"
        dest = OUT / "android" / abi
        dest.mkdir(parents=True, exist_ok=True)
        # Named lib*.so so Android installs it as an executable next to the app's native libraries.
        shutil.copy2(built, dest / "libsyncthing.so")
        built.unlink()
        log(f"-> {dest / 'libsyncthing.so'} ({(dest / 'libsyncthing.so').stat().st_size // 1024} KB)")
    shutil.copy2(tree / "LICENSE", OUT / "android" / "syncthing-LICENSE.txt")


if __name__ == "__main__":
    what = sys.argv[1] if len(sys.argv) > 1 else "all"
    if what in ("windows", "all"):
        windows()
    if what in ("android", "all"):
        android()
