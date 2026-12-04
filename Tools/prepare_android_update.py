#!/usr/bin/env python3
"""Generate update.json and SHA256SUMS.txt next to a verified Android release APK."""

import argparse
import hashlib
import json
from pathlib import Path
import re
import subprocess


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    parser.add_argument("--build-tools", type=Path, required=True, help="Android SDK build-tools directory")
    args = parser.parse_args()

    apk = args.apk
    if not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9._-]{0,119}\.apk", apk.name):
        parser.error("use a simple .apk asset filename")
    if not apk.is_file() or not 0 < apk.stat().st_size <= 512 * 1024 * 1024:
        parser.error("expected an APK no larger than 512 MiB")

    subprocess.run([args.build_tools / "apksigner", "verify", apk], check=True)
    details = subprocess.check_output([args.build_tools / "aapt2", "dump", "badging", apk], text=True)
    package = re.search(
        r"^package: name='com\.xhyyxl\.paperbutterfly' versionCode='([1-9][0-9]*)' "
        r"versionName='([0-9]{1,9}\.[0-9]{1,9}\.[0-9]{1,9})'",
        details,
        re.MULTILINE,
    )
    minimum = re.search(r"^(?:minSdkVersion|sdkVersion):'([0-9]+)'", details, re.MULTILINE)
    if not package or not minimum or int(minimum[1]) < 26 or "application-debuggable" in details:
        parser.error("expected a non-debuggable PaperButterfly release APK with a stable version")

    digest = hashlib.sha256()
    with apk.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    sha = digest.hexdigest()
    manifest = {
        "tag": "v" + package[2],
        "versionName": package[2],
        "versionCode": int(package[1]),
        "minSdk": int(minimum[1]),
        "apk": apk.name,
        "sha256": sha,
    }
    apk.with_name("update.json").write_text(json.dumps(manifest, indent=2) + "\n")
    apk.with_name("SHA256SUMS.txt").write_text(f"{sha}  {apk.name}\n")
    print(f"Prepared {manifest['tag']} (versionCode {manifest['versionCode']})")


if __name__ == "__main__":
    main()
