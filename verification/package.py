"""Build one 0.1.18 unsigned release APK and its independent .dev test variant.

Use Python 3.11+, Zig 0.14.1 and a toolchain folder as described in BUILD.md.
The two variants always use the same DEX, resources and native bytes.
"""
import argparse
import hashlib
import os
from pathlib import Path
import shutil
import subprocess
import sys
from zipfile import ZIP_DEFLATED, ZipFile

PROJECT = Path(__file__).resolve().parents[1]
SOURCE = PROJECT / "app/src/main"
PACKAGE = "dev.zoop.player"
VERSION = "0.1.18"
CODE = "20"
ABIS = ("arm64-v8a", "armeabi-v7a", "x86", "x86_64")
LIBS = ("libvlc.so", "libvlcjni.so", "libc++_shared.so")


def run(*args):
    subprocess.run([str(a) for a in args], check=True)


def executable(path):
    return path.with_suffix(".exe") if os.name == "nt" else path


def verified(path, digest):
    with path.open("rb") as stream:
        if hashlib.file_digest(stream, "sha256").hexdigest() != digest:
            raise ValueError(f"Unexpected SHA-256 for {path.name}")
    return path


def pins(name):
    lines = Path(__file__).with_name(name + ".sha256").read_text().splitlines()
    return {name: digest for digest, name in (row.split() for row in lines)}


def dependencies(tools, out, vlc):
    jars = []
    paths = [verified(PROJECT / "dependencies/runtime" / n, h) for n, h in pins("runtime").items()]
    paths.append(verified(vlc, pins("engines")[vlc.name]))
    for path in paths:
        if path.suffix == ".aar":
            dest = out / (path.stem + ".jar")
            with ZipFile(path) as aar:
                dest.write_bytes(aar.read("classes.jar"))
                folders = {vlc.name: "vlc", "media3-exoplayer-1.11.1.aar": "exo",
                           "core-1.6.0.aar": "core", "lifecycle-runtime-2.3.1.aar": "lifecycle",
                           "annotation-experimental-1.3.1.aar": "annotation"}
                for name in aar.namelist():
                    if name.startswith("res/") and not name.endswith("/"):
                        if path.name not in folders:
                            raise ValueError(f"Review new resources in {path.name}")
                        aar.extract(name, out / folders[path.name])
            path = dest
        jars.append(path)
    return sorted(jars, key=lambda p: p.name)


def managed_inputs(out, jars):
    """Compare compiled-code inputs independently of ZIP timestamps and native architecture."""
    digest = hashlib.sha256()
    def add(key, data):
        digest.update(key.encode() + b'\0' + hashlib.sha256(data).digest())
    for directory, ext in ((out / "R", "*.java"), (SOURCE / "java", "*.kt")):
        for f in sorted(directory.rglob(ext)):
            add(f.relative_to(directory).as_posix(), f.read_bytes())
    for path in jars:
        with ZipFile(path) as jar:
            for name in sorted(jar.namelist()):
                if not name.endswith("/"):
                    add(name, jar.read(name))
    return digest.hexdigest()


def build(tools, out, abi, reuse=None):
    # A clean output directory avoids picking up classes or libraries from another target.
    out.mkdir(parents=True, exist_ok=False)
    for name in ("R", "java", "dex"):
        (out / name).mkdir()
    jdk = tools / "jdk"
    bt = tools / "sdk/build-tools/35.0.0"
    android = tools / "sdk/platforms/android-36/android.jar"
    java = executable(jdk / "bin/java")
    os.environ["JAVA_HOME"] = str(jdk)
    vlc = PROJECT / "engines" / f"libvlc-{abi}.aar"
    jars = dependencies(tools, out, vlc)
    print(f"{abi} verified {len(jars)} runtime inputs", flush=True)
    manifest = (SOURCE / "AndroidManifest.xml").read_text(encoding="utf-8")
    (out / "AndroidManifest.xml").write_text(
        manifest.replace("<manifest xmlns:", f'<manifest package="{PACKAGE}" xmlns:'),
        encoding="utf-8")
    assets = out / "assets"
    shutil.copytree(SOURCE / "assets", assets)
    shutil.copytree(PROJECT / "engines" / abi / "assets", assets, dirs_exist_ok=True)
    aapt = executable(bt / "aapt2")
    for name, folder in (("app", SOURCE), ("exo", out / "exo"), ("vlc", out / "vlc"),
                         ("core", out / "core"), ("lifecycle", out / "lifecycle"),
                         ("annotation", out / "annotation")):
        run(aapt, "compile", "--dir", folder / "res", "-o", out / (name + ".zip"))
    link = [aapt, "link", "--manifest", out / "AndroidManifest.xml", "-I", android,
            "--min-sdk-version", "34", "--target-sdk-version", "36", "--version-code", CODE,
            "--extra-packages", "androidx.media3.exoplayer:org.videolan:androidx.core:androidx.lifecycle.runtime",
            out / "annotation.zip", out / "core.zip", out / "lifecycle.zip",
            out / "exo.zip", out / "vlc.zip", "-R", out / "app.zip",
            "--auto-add-overlay"]
    run(*link, "--version-name", VERSION, "-o", out / "release-res.zip", "--java", out / "R")
    run(*link, "--version-name", VERSION + "-test", "-o", out / "dev-res.zip",
        "--rename-manifest-package", PACKAGE + ".dev")
    # AAPT2 on Windows embeds backslashes for nested asset paths. Write ZIP paths directly.
    for variant in ("dev", "release"):
        with ZipFile(out / (variant + "-res.zip"), "a", compression=ZIP_DEFLATED) as res:
            for path in sorted(assets.rglob("*")):
                if path.is_file():
                    res.write(path, "assets/" + path.relative_to(assets).as_posix())
    key = managed_inputs(out, jars)
    (out / "managed.sha256").write_text(key + "\n", encoding="ascii")
    run(sys.executable, PROJECT / "verification/native.py", vlc, jdk, out / "preview")
    if reuse and (reuse / "managed.sha256").read_text().strip() == key:
        for item in ("ids.jar", "zoop.jar", "dex/classes.dex"):
            shutil.copyfile(reuse / item, out / item)
        print("Using identical managed inputs from the same release build", flush=True)
    else:
        run(executable(jdk / "bin/javac"), "-encoding", "UTF-8", "-d", out / "java",
            *sorted((out / "R").rglob("*.java")))
        cp = os.pathsep.join(map(str, [android, out / "java", *jars]))
        run(java, "-Xmx1300m", "-cp", tools / "gradle/lib/*",
            "org.jetbrains.kotlin.cli.jvm.K2JVMCompiler", "-jvm-target", "17",
            "-no-stdlib", "-no-reflect", "-classpath", cp, "-d", out / "zoop.jar",
            *sorted((SOURCE / "java").rglob("*.kt")))
        run(executable(jdk / "bin/jar"), "cf", out / "ids.jar", "-C", out / "java", ".")
        run(java, "-Xmx1450m", "-cp", bt / "lib/d8.jar", "com.android.tools.r8.D8",
            "--release", "--min-api", "34", "--lib", android, "--output", out / "dex",
            out / "ids.jar", out / "zoop.jar", *jars)
    for variant in ("dev", "release"):
        package = out / (variant + "-unaligned.zip")
        shutil.copyfile(out / (variant + "-res.zip"), package)
        prefix = f"lib/{abi}/"
        with ZipFile(package, "a", compression=ZIP_DEFLATED) as apk, ZipFile(vlc) as aar:
            for dex in sorted((out / "dex").glob("*.dex")):
                apk.write(dex, dex.name)
            bridge = out / "preview/libs" / abi / "libnyxpreview.so"
            apk.write(bridge, prefix + bridge.name)
            for lib in LIBS:
                apk.writestr(prefix + lib, aar.read(f"jni/{abi}/{lib}"))
        result = out / f"Riffwren-{VERSION}-{abi}-{variant}-unsigned.apk"
        align = executable(bt / "zipalign")
        run(align, "-P", "16", "4", package, result)
        run(align, "-c", "-P", "16", "4", result)
        info = subprocess.check_output([aapt, "dump", "badging", result]).decode()
        app = PACKAGE if variant == "release" else PACKAGE + ".dev"
        ver = VERSION if variant == "release" else VERSION + "-test"
        if not info.startswith(f"package: name='{app}' versionCode='{CODE}' versionName='{ver}' "):
            raise ValueError("Package or version mismatch")
        if f"native-code: '{abi}'" not in info.splitlines() or "application-debuggable" in info:
            raise ValueError("ABI or debug flag mismatch")
        print(result.name, result.stat().st_size, flush=True)


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("toolchain", type=Path)
    cli.add_argument("abi", choices=ABIS)
    cli.add_argument("output", type=Path, help="new folder")
    cli.add_argument("--reuse", type=Path, help="trusted build of this release with the same compiler and SDK")
    args = cli.parse_args()
    build(args.toolchain.resolve(), args.output.resolve(), args.abi, args.reuse)
