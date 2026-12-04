#!/bin/bash
set -euo pipefail

if [[ $# -gt 1 ]]; then
  echo "Usage: $0 [booted simulator UDID]" >&2
  exit 2
fi
device=${1:-booted}
source_dir=$(cd "$(dirname "$0")" && pwd -P)
work=$(mktemp -d "${TMPDIR:-/tmp}/paperbutterfly-openui-probe.XXXXXXXX")
trap 'rm -rf "$work"' EXIT
cp "$source_dir"/{package.json,package-lock.json,*.mjs,Probe.swift,savings.openui,expected.json} "$work/"
cd "$work"

export OPENUI_TELEMETRY_DISABLED=1
npm ci --include=dev --no-audit --no-fund
npm run build
sdk=$(xcrun --sdk iphonesimulator --show-sdk-path)
xcrun --sdk iphonesimulator swiftc -O -sdk "$sdk" \
  -target "$(uname -m)-apple-ios18.0-simulator" Probe.swift -o .build/OpenUIProbe
# The host sandbox launcher clears DYLD variables. Restore the selected
# simulator's runtime root before executing the iOS binary inside the sandbox.
runtime_root=$(xcrun simctl getenv "$device" SIMULATOR_ROOT)
xcrun simctl spawn "$device" /usr/bin/sandbox-exec -p '(version 1)(allow default)(deny network*)' \
  /usr/bin/env "DYLD_ROOT_PATH=$runtime_root" "$PWD/.build/OpenUIProbe" \
  "$PWD/.build/probe.js" "$PWD/savings.openui" > .build/actual.json

node --input-type=module <<'JS'
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";

const actual = JSON.parse(readFileSync(".build/actual.json", "utf8"));
const expected = JSON.parse(readFileSync("expected.json", "utf8"));
console.log(JSON.stringify(actual, null, 2));
assert.deepStrictEqual(actual, expected, "iOS simulator output differs from expected.json");
console.log("PASS: iOS JavaScriptCore matched expected.json");
JS
