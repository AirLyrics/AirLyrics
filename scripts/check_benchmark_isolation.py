"""Check S1's signed arm64 Benchmark APK against its frozen Release baseline."""

import argparse
import hashlib
import re
import subprocess
from pathlib import Path
from zipfile import ZipFile

BASELINE = "520637027698ca33bb71a34c7a8972edccabe2678429077cfe258020742006b7"
MARKER = "assets/airlyrics-benchmark.txt"
LIBRARY = "lib/arm64-v8a/libairlyrics_lyrics.so"
UPDATER = (
    "android.permission.REQUEST_INSTALL_PACKAGES",
    "android.content.pm.action.CONFIRM_INSTALL",
    "android.settings.MANAGE_UNKNOWN_APP_SOURCES",
    "com.andsi.airlyrics.app.update.AppUpdateInstallReceiver",
)


def require(condition, message):
    if not condition:
        raise SystemExit(message)


def signer(apk):
    report = subprocess.check_output(
        ["apksigner", "verify", "--print-certs", apk], text=True
    )
    pattern = r"^(?:Signer #\d+|V\d+ Signer:) certificate SHA-256 digest: ([0-9a-fA-F]{64})$"
    digests = set(re.findall(pattern, report, re.M))
    require(len(digests) == 1, f"{apk}: expected one signer")
    return digests.pop().lower()


def inspect(apk, *, benchmark):
    manifest = subprocess.check_output(
        ["aapt2", "dump", "xmltree", "--file", "AndroidManifest.xml", apk], text=True
    )
    package = "com.andsi.airlyrics" + (".benchmark" if benchmark else "")
    require(f'A: package="{package}"' in manifest, f"{apk}: expected {package}")
    if ":debuggable(" in manifest:
        require(re.search(r":debuggable\(\w+\)=false\b", manifest), f"{apk}: debuggable")
    require(re.search(r":extractNativeLibs\(\w+\)=false\b", manifest), f"{apk}: JNI extraction")
    for item in UPDATER:
        require((item in manifest) == (not benchmark), f"{apk}: unexpected state for {item}")

    with ZipFile(apk) as archive:
        require(archive.namelist().count(MARKER) == int(benchmark), f"{apk}: wrong marker count")
        if benchmark:
            require(archive.read(MARKER) == b"AirLyrics Benchmark\n", f"{apk}: invalid marker")
        libs = [entry for entry in archive.namelist() if entry.startswith("lib/")]
        require(libs == [LIBRARY], f"{apk}: unexpected native libraries {libs}")
        digest = hashlib.sha256(archive.read(LIBRARY)).hexdigest()
    cert = signer(apk)
    print(f"{package} signer={cert} arm64={digest}")
    return cert, digest


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("release", type=Path)
    parser.add_argument("benchmark", type=Path)
    parser.add_argument("debug_sha256", help="Debug certificate SHA-256 from :app:signingReport")
    args = parser.parse_args()
    baseline = hashlib.sha256(args.release.read_bytes()).hexdigest()
    require(baseline == BASELINE, "Wrong S1 Release baseline")
    release_cert, release_lib = inspect(args.release, benchmark=False)
    debug_cert, benchmark_lib = inspect(args.benchmark, benchmark=True)
    require(debug_cert != release_cert, "Benchmark uses the Release certificate")
    require(debug_cert == args.debug_sha256.replace(":", "").lower(), "Wrong debug certificate")
    require(release_lib == benchmark_lib, "Benchmark JNI differs from Release")
    print("Benchmark APK isolation verified")


if __name__ == "__main__":
    main()
