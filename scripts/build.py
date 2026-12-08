#!/usr/bin/env python3
"""
Portable cross-platform builder for RoadOS (Launcher, OBD Ultra, BT Music).
Auto-discovers Android SDK build-tools & JDK on Windows, macOS, and Linux,
compiles, dexes, zipaligns, and signs debug APKs into dist/ and */build/.
"""

import argparse
import glob
import os
import platform
import shutil
import subprocess
import sys
import zipfile


ROOT_DIR = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
DIST_DIR = os.path.join(ROOT_DIR, "dist")

MODULES = [
    ("launcher", "roados-launcher", "roados-launcher.apk"),
    ("obd", "roados-obd", "roados-obd.apk"),
    ("btmusic", "roados-btmusic", "roados-btmusic.apk"),
]


def find_sdk_root():
    candidates = [
        os.environ.get("ANDROID_HOME"),
        os.environ.get("ANDROID_SDK_ROOT"),
        os.path.join(os.environ.get("LOCALAPPDATA", ""), "Android", "Sdk"),
        os.path.expanduser("~/Library/Android/sdk"),
        os.path.expanduser("~/Android/Sdk"),
        "/usr/lib/android-sdk",
    ]
    for c in candidates:
        if c and os.path.isdir(os.path.join(c, "build-tools")) and os.path.isdir(os.path.join(c, "platforms")):
            return c
    raise FileNotFoundError(
        "Android SDK not found. Set ANDROID_HOME or install Android SDK Build-Tools + Platform 34."
    )


def pick_latest_subdir(parent, prefer=None):
    dirs = [d for d in os.listdir(parent) if os.path.isdir(os.path.join(parent, d))]
    if not dirs:
        raise FileNotFoundError(f"No versions found in {parent}")
    if prefer and prefer in dirs:
        return os.path.join(parent, prefer)
    dirs.sort(key=lambda s: [int(p) if p.isdigit() else p for p in s.replace("-", ".").split(".")])
    return os.path.join(parent, dirs[-1])


def find_java_bin():
    java_home = os.environ.get("JAVA_HOME")
    if java_home and os.path.isdir(os.path.join(java_home, "bin")):
        return os.path.join(java_home, "bin")
    if platform.system() == "Windows":
        jdks = sorted(glob.glob(r"C:\Program Files\Java\jdk*\bin") + glob.glob(r"C:\Program Files\Android\Android Studio\jbr\bin"))
        if jdks:
            return jdks[-1]
    javac = shutil.which("javac")
    if javac and "Oracle\\Java\\javapath" not in javac:
        return os.path.dirname(os.path.realpath(javac))
    raise FileNotFoundError("JDK (javac/java/keytool) not found. Install JDK 11+ or set JAVA_HOME.")


def exe_name(base):
    return base + ".exe" if platform.system() == "Windows" else base


def run(cmd):
    res = subprocess.run(cmd, stdin=subprocess.DEVNULL)
    if res.returncode != 0:
        raise RuntimeError(f"Command failed ({res.returncode}): {' '.join(cmd)}")
    return res


def ensure_keystore(ks_path, keytool_bin):
    if os.path.exists(ks_path):
        return
    os.makedirs(os.path.dirname(ks_path), exist_ok=True)
    run([
        keytool_bin, "-genkeypair", "-v",
        "-keystore", ks_path,
        "-storepass", "android",
        "-keypass", "android",
        "-alias", "androiddebugkey",
        "-keyalg", "RSA", "-keysize", "2048", "-validity", "10000",
        "-dname", "CN=Android Debug,O=Android,C=US",
    ])


def build_module(name, folder, apk_name, tools):
    proj = os.path.join(ROOT_DIR, folder)
    bdir = os.path.join(proj, "build")
    rdir = os.path.join(bdir, "res")
    gdir = os.path.join(bdir, "gen")
    odir = os.path.join(bdir, "obj")
    ddir = os.path.join(bdir, "dex")

    for d in (rdir, gdir, odir, ddir):
        if os.path.exists(d):
            shutil.rmtree(d)
        os.makedirs(d, exist_ok=True)

    ks = os.path.join(bdir, "debug.keystore")
    ensure_keystore(ks, tools["keytool"])

    res_root = os.path.join(proj, "res")
    for root, _, files in os.walk(res_root):
        for fn in files:
            run([tools["aapt2"], "compile", os.path.join(root, fn), "-o", rdir])

    flats = [os.path.join(rdir, f) for f in os.listdir(rdir) if f.endswith(".flat")]
    unaligned = os.path.join(bdir, "unaligned.apk")
    aligned = os.path.join(bdir, "aligned.apk")
    final_apk = os.path.join(bdir, apk_name)
    for f in (unaligned, aligned, final_apk):
        if os.path.exists(f):
            os.remove(f)

    manifest = os.path.join(proj, "AndroidManifest.xml")
    run([
        tools["aapt2"], "link",
        "--manifest", manifest,
        "-I", tools["android_jar"],
        "--java", gdir,
        "-o", unaligned,
        "--auto-add-overlay",
    ] + flats)

    java_files = []
    for sroot in (gdir, os.path.join(proj, "src")):
        for root, _, files in os.walk(sroot):
            for fn in files:
                if fn.endswith(".java"):
                    java_files.append(os.path.join(root, fn))

    run([
        tools["javac"], "-source", "11", "-target", "11", "-encoding", "UTF-8",
        "-classpath", tools["android_jar"],
        "-d", odir,
    ] + java_files)

    class_files = []
    for root, _, files in os.walk(odir):
        for fn in files:
            if fn.endswith(".class"):
                class_files.append(os.path.join(root, fn))

    run([
        tools["java"], "-Xmx1024M", "-cp", tools["d8_jar"], "com.android.tools.r8.D8",
        "--min-api", "24", "--lib", tools["android_jar"], "--output", ddir,
    ] + class_files)

    dex_path = os.path.join(ddir, "classes.dex")
    with zipfile.ZipFile(unaligned, "a", compression=zipfile.ZIP_DEFLATED) as zf:
        zf.write(dex_path, "classes.dex")

    run([tools["zipalign"], "-f", "4", unaligned, aligned])
    run([
        tools["java"], "-Xmx512M", "-jar", tools["apksigner_jar"],
        "sign", "--ks", ks, "--ks-pass", "pass:android",
        "--key-pass", "pass:android", "--ks-key-alias", "androiddebugkey",
        "--out", final_apk, aligned,
    ])

    os.makedirs(DIST_DIR, exist_ok=True)
    dist_apk = os.path.join(DIST_DIR, apk_name)
    shutil.copyfile(final_apk, dist_apk)
    print(f"[OK] {name:10s} -> {dist_apk} ({os.path.getsize(dist_apk):,} bytes)")


def main():
    parser = argparse.ArgumentParser(description="Build RoadOS Android Stereo APKs")
    parser.add_argument(
        "targets", nargs="*", choices=["all", "launcher", "obd", "btmusic"], default=["all"],
        help="Modules to build (default: all)",
    )
    args = parser.parse_args()

    sdk_root = find_sdk_root()
    build_tools = pick_latest_subdir(os.path.join(sdk_root, "build-tools"), prefer="34.0.0")
    platform_dir = pick_latest_subdir(os.path.join(sdk_root, "platforms"), prefer="android-34")
    java_bin = find_java_bin()

    tools = {
        "aapt2": os.path.join(build_tools, exe_name("aapt2")),
        "zipalign": os.path.join(build_tools, exe_name("zipalign")),
        "d8_jar": os.path.join(build_tools, "lib", "d8.jar"),
        "apksigner_jar": os.path.join(build_tools, "lib", "apksigner.jar"),
        "android_jar": os.path.join(platform_dir, "android.jar"),
        "javac": os.path.join(java_bin, exe_name("javac")),
        "java": os.path.join(java_bin, exe_name("java")),
        "keytool": os.path.join(java_bin, exe_name("keytool")),
    }

    selected = [m for m in MODULES if "all" in args.targets or m[0] in args.targets]
    print(f"Using SDK: {build_tools} | Platform: {os.path.basename(platform_dir)}")
    for mod in selected:
        build_module(*mod, tools)


if __name__ == "__main__":
    try:
        main()
    except Exception as exc:
        print(f"[ERROR] {exc}", file=sys.stderr)
        sys.exit(1)
