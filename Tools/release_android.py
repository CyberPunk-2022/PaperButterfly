#!/usr/bin/env python3
"""Sign an Android CI artifact locally, or deliver and verify it on both repositories."""

import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import time
from urllib.error import HTTPError, URLError
from urllib.parse import urlencode, urlsplit
from urllib.request import Request, urlopen

from prepare_android_update import apk_manifest, write_update_files


REPO = "CyberPunk-2022/PaperButterfly"
GITHUB = f"https://api.github.com/repos/{REPO}/releases"
GITCODE = f"https://api.gitcode.com/api/v5/repos/{REPO}/releases"
SIGNING_SERVICE = "com.xhyyxl.paperbutterfly.android-release"
GITCODE_SERVICE = "com.xhyyxl.paperbutterfly.gitcode-release"
SIGNING_CERT = "bd2ffe1cfe5dcaa69c31ba06134edc8c9657e677024043767ebd993dddd272c9"
KEYSTORE = Path.home() / "Library/Application Support/PaperButterfly/Signing/paperbutterfly-release.p12"
UNSIGNED_ARTIFACT = "android-release-unsigned"


def keychain_password(service):
    result = subprocess.run(
        ["security", "find-generic-password", "-s", service, "-a", "paperbutterfly", "-w"],
        capture_output=True,
    )
    return result.stdout.rstrip(b"\n") if result.returncode == 0 else None


def gh_json(*args):
    return json.loads(subprocess.check_output(["gh", *args]))


def api_json(url, *, method="GET", payload=None, token=None, allow_missing=False):
    if token:
        separator = "&" if urlsplit(url).query else "?"
        url += separator + urlencode({"access_token": token})
    request = Request(
        url, method=method, data=json.dumps(payload).encode() if payload is not None else None,
        headers={"User-Agent": "PaperButterfly-release", "Content-Type": "application/json"},
    )
    try:
        with urlopen(request, timeout=25) as response:
            return json.load(response)
    except HTTPError as error:
        if allow_missing and error.code == 404:
            return None
        raise ValueError(f"{urlsplit(url).hostname}: {method} returned HTTP {error.code}") from None
    except URLError:
        raise ValueError(f"{urlsplit(url).hostname}: {method} could not connect") from None


def tag_commit(host, tag):
    ref = f"refs/tags/{tag}"
    output = subprocess.check_output(["git", "ls-remote", f"https://{host}/{REPO}.git", ref, ref + "^{}"], text=True)
    refs = dict((name, sha) for sha, name in (line.split() for line in output.splitlines()))
    if ref not in refs:
        raise ValueError(f"{tag} does not exist on {host}")
    return refs.get(ref + "^{}", refs[ref])


def release_apk(directory, tag):
    return directory / f"PaperButterfly-{tag[1:]}-android.apk"


def verify_signer(apk, build_tools):
    details = subprocess.check_output([build_tools / "apksigner", "verify", "--print-certs", apk], text=True)
    certs = re.findall(r"^Signer #\d+ certificate SHA-256 digest: ([0-9a-fA-F]+)$", details, re.MULTILINE)
    if [cert.lower() for cert in certs] != [SIGNING_CERT]:
        raise ValueError("APK signer does not match the first PaperButterfly release certificate")


def sign_apk(unsigned, apk, build_tools):
    if not KEYSTORE.is_file():
        raise ValueError("Android release keystore is missing")
    password = keychain_password(SIGNING_SERVICE)
    if not password:
        raise ValueError("Android release signing password is unavailable in the Mac Keychain")
    aligned = unsigned.with_name("aligned.apk")
    subprocess.run([build_tools / "zipalign", "-P", "16", "-f", "4", unsigned, aligned], check=True)
    subprocess.run(
        [build_tools / "apksigner", "sign", "--ks", KEYSTORE, "--ks-key-alias", "paperbutterfly",
         "--ks-pass", "stdin", "--v4-signing-enabled", "false", "--out", apk, aligned],
        input=password + b"\n", check=True,
    )
    verify_signer(apk, build_tools)


def prepare(tag, run_id, directory, build_tools):
    if directory.exists():
        raise ValueError("choose a new output directory for the signed bundle")
    sha = tag_commit("github.com", tag)
    run = gh_json("api", f"repos/{REPO}/actions/runs/{run_id}")
    if (run["path"], run["event"], run["conclusion"], run["head_branch"], run["head_sha"]) != (
        ".github/workflows/ci.yml", "push", "success", tag, sha,
    ):
        raise ValueError("choose a successful CI run triggered by the requested GitHub tag")
    if gh_json("api", f"repos/{REPO}/compare/{sha}...main")["status"] not in {"identical", "ahead"}:
        raise ValueError("the tagged commit must be on main")
    directory.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=directory.parent) as temporary:
        work = Path(temporary)
        subprocess.run(
            ["gh", "run", "download", str(run_id), "--repo", REPO, "--name", UNSIGNED_ARTIFACT, "--dir", work],
            check=True,
        )
        bundle = work / "bundle"
        bundle.mkdir()
        apk = release_apk(bundle, tag)
        sign_apk(work / "app-release-unsigned.apk", apk, build_tools)
        manifest = apk_manifest(apk, build_tools)
        if manifest["tag"] != tag:
            raise ValueError("signed APK version does not match the requested tag")
        write_update_files(apk, manifest)
        bundle.rename(directory)
    print(f"Signed release bundle: {directory}")


def local_bundle(directory, tag, build_tools):
    apk = release_apk(directory, tag)
    verify_signer(apk, build_tools)
    manifest = apk_manifest(apk, build_tools)
    update = directory / "update.json"
    sums = directory / "SHA256SUMS.txt"
    if manifest["tag"] != tag or json.loads(update.read_text()) != manifest:
        raise ValueError("update.json does not match the signed APK and tag")
    if sums.read_text() != f"{manifest['sha256']}  {apk.name}\n":
        raise ValueError("SHA256SUMS.txt does not match the signed APK")
    files = {path.name: path for path in (apk, update, sums)}
    digests = {apk.name: "sha256:" + manifest["sha256"]}
    digests.update({path.name: "sha256:" + hashlib.sha256(path.read_bytes()).hexdigest() for path in (update, sums)})
    return manifest, files, digests


def missing_assets(release, expected, site):
    assets = {a["name"]: a.get("digest") for a in release["assets"] if a.get("type") != "source"}
    if any(expected.get(name) != digest or not digest for name, digest in assets.items()):
        raise ValueError(f"{site} already has a different or unexpected attachment; review it before proceeding")
    return expected.keys() - assets.keys()


def check_public(tag, digests):
    github = api_json(f"{GITHUB}/tags/{tag}")
    gitcode = api_json(f"{GITCODE}/tags/{tag}")
    for site, release in (("GitHub", github), ("GitCode", gitcode)):
        if release["tag_name"] != tag or release.get("draft") or release["prerelease"] or missing_assets(release, digests, site):
            raise ValueError(f"{site} does not have the complete public {tag} release")
    if github["name"] != gitcode["name"] or github["body"].strip() != gitcode["body"].strip():
        raise ValueError("public release title or release notes differ between the two repositories")
    print(f"{tag}: public on both repositories; all three attachment hashes and release notes match")


def check_version(manifest):
    for site, url in (("GitHub", f"{GITHUB}/latest"), ("GitCode", f"{GITCODE}/latest?type=latest")):
        latest = api_json(url)
        if latest["tag_name"] == manifest["tag"]:
            continue
        asset = next(asset for asset in latest["assets"] if asset["name"] == "update.json")
        current = api_json(asset["browser_download_url"])
        if int(current["versionCode"]) >= manifest["versionCode"]:
            raise ValueError(f"APK versionCode must exceed the latest {site} release")


def github_draft(tag, title, notes_path, files, digests):
    # The REST list includes drafts for authenticated maintainers.
    releases = subprocess.check_output(
        ["gh", "api", "--paginate", f"repos/{REPO}/releases?per_page=100",
         "--jq", f'.[] | select(.tag_name == "{tag}")'],
    ).splitlines()
    if len(releases) > 1:
        raise ValueError(f"more than one GitHub release found for {tag}")
    if releases:
        release = json.loads(releases[0])
    else:
        subprocess.run(
            ["gh", "release", "create", tag, "--repo", REPO, "--verify-tag", "--draft",
             "--title", title, "--notes-file", notes_path],
            check=True,
        )
        release = gh_json("release", "view", tag, "--repo", REPO, "--json", "assets,body,name,isDraft,isPrerelease")
        release["draft"] = release["isDraft"]
        release["prerelease"] = release["isPrerelease"]
    check_notes(release, title, notes_path.read_text(), "GitHub")
    if release["prerelease"]:
        raise ValueError("GitHub release is marked as a prerelease; review it before proceeding")
    missing = missing_assets(release, digests, "GitHub")
    if missing:
        if not release["draft"]:
            raise ValueError("GitHub release is already public with missing files; review it before proceeding")
        subprocess.run(["gh", "release", "upload", tag, "--repo", REPO, *(files[name] for name in sorted(missing))], check=True)
        assets = gh_json("release", "view", tag, "--repo", REPO, "--json", "assets")
        if missing_assets(assets, digests, "GitHub"):
            raise ValueError("GitHub draft attachments are incomplete")
    return release["draft"]


def check_notes(release, title, notes, site):
    if release["name"] != title or release["body"].strip() != notes.strip():
        raise ValueError(f"{site} release title or notes differ from the requested release")


def gitcode_latest(tag, title, notes, files, digests):
    lookup = f"{GITCODE}/tags/{tag}"
    release = api_json(lookup, allow_missing=True)
    if release:
        check_notes(release, title, notes, "GitCode")
        missing = missing_assets(release, digests, "GitCode")
        if not release["prerelease"]:
            if missing:
                raise ValueError("GitCode release is already public with missing files; review it before proceeding")
            return
    token = keychain_password(GITCODE_SERVICE)
    if not token:
        raise ValueError("GitHub draft is ready. Publish the same title, notes and three files in GitCode, then retry.")
    token = token.decode()
    if not release:
        release = api_json(lookup, token=token, allow_missing=True)
    if not release:
        release = api_json(GITCODE, method="POST", token=token, payload={
            "tag_name": tag, "name": title, "body": notes, "release_status": "pre",
        })
    check_notes(release, title, notes, "GitCode")
    if not release["prerelease"]:
        raise ValueError("GitCode did not provide a prerelease for uploading")
    for name in sorted(missing_assets(release, digests, "GitCode")):
        query = urlencode({"file_name": name})
        upload = api_json(f"{GITCODE}/{tag}/upload_url?{query}", token=token)
        if urlsplit(upload["url"]).scheme != "https":
            raise ValueError("GitCode attachment upload requires HTTPS")
        file = files[name]
        with file.open("rb") as data:
            headers = {**upload["headers"], "Content-Length": str(file.stat().st_size)}
            try:
                with urlopen(Request(upload["url"], data=data, headers=headers, method="PUT"), timeout=300):
                    pass
            except HTTPError as error:
                raise ValueError(f"GitCode upload of {name} returned HTTP {error.code}") from None
            except URLError:
                raise ValueError(f"GitCode upload of {name} could not connect") from None
    for _ in range(6):
        release = api_json(lookup, token=token)
        if not missing_assets(release, digests, "GitCode"):
            break
        time.sleep(5)
    else:
        raise ValueError("GitCode prerelease attachments are incomplete; retry after uploads are processed")
    api_json(
        f"{GITCODE}/{tag}", method="PATCH", token=token,
        payload={"name": title, "body": notes, "release_status": "latest"},
    )


def publish(tag, directory, build_tools, notes_path):
    if tag_commit("github.com", tag) != tag_commit("gitcode.com", tag):
        raise ValueError("GitHub and GitCode tags must point to the same commit")
    manifest, files, digests = local_bundle(directory, tag, build_tools)
    notes = notes_path.read_text()
    if not notes.strip():
        raise ValueError("release notes must contain text")
    title = f"纸蝴蝶 PaperButterfly {tag}"
    check_version(manifest)
    gh_is_draft = github_draft(tag, title, notes_path, files, digests)
    gitcode_latest(tag, title, notes, files, digests)
    if gh_is_draft:
        subprocess.run(["gh", "release", "edit", tag, "--repo", REPO, "--draft=false", "--latest"], check=True)
    check_public(tag, digests)


def main():
    sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
    default_sdk = Path(sdk) if sdk else Path.home() / "Library/Android/sdk"
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--build-tools", type=Path, default=default_sdk / "build-tools/36.0.0")
    commands = parser.add_subparsers(dest="command", required=True)
    for name in ("prepare", "publish", "verify"):
        command = commands.add_parser(name)
        command.add_argument("tag")
        command.add_argument("directory", type=Path)
        if name == "prepare":
            command.add_argument("--run", required=True, type=int, help="successful tagged GitHub CI run ID")
        if name == "publish":
            command.add_argument("--notes", required=True, type=Path)
    args = parser.parse_args()
    if not re.fullmatch(r"v(?:0|[1-9][0-9]{0,8})(?:\.(?:0|[1-9][0-9]{0,8})){2}", args.tag):
        parser.error("expected a stable vMAJOR.MINOR.PATCH tag")
    try:
        if args.command == "prepare":
            prepare(args.tag, args.run, args.directory, args.build_tools)
        elif args.command == "publish":
            publish(args.tag, args.directory, args.build_tools, args.notes)
        else:
            _, _, digests = local_bundle(args.directory, args.tag, args.build_tools)
            check_public(args.tag, digests)
    except (ValueError, OSError, subprocess.CalledProcessError, KeyError, StopIteration) as error:
        print(f"Release error: {error}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
