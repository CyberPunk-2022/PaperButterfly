import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { readFileSync } from "node:fs";
import { join } from "node:path";
import { fileURLToPath } from "node:url";

const dir = fileURLToPath(new URL(".", import.meta.url));
const adb = process.env.ANDROID_HOME ? join(process.env.ANDROID_HOME, "platform-tools/adb") : "adb";
const [serial] = process.argv.slice(2);
const targetArgs = serial ? ["-s", serial] : [];
const shell = (args) => execFileSync(adb, [...targetArgs, ...args], { encoding: "utf8" });
const metadata = JSON.parse(readFileSync(join(dir, "android/build/outputs/apk/release/output-metadata.json")));
assert.equal(metadata.elements.length, 1);
const apk = join(dir, "android/build/outputs/apk/release", metadata.elements[0].outputFile);
const expected = JSON.parse(readFileSync(join(dir, ".build/suite.json")));
shell(["install", "-r", apk]);
const output = shell(["shell", "am", "instrument", "-w", "com.xhyyxl.openui.probe/.Probe"]);
const result = output.match(/^INSTRUMENTATION_RESULT: actual=([A-Za-z0-9+/=]+)\r?$/m);
if (!result || !/^INSTRUMENTATION_CODE: -1\r?$/m.test(output)) {
  throw new Error("Probe instrumentation failed\n" + output);
}
const actual = JSON.parse(Buffer.from(result[1], "base64").toString("utf8"));
assert.equal(actual.length, expected.length);
for (const [i, entry] of actual.entries()) {
  assert.equal(entry.name, expected[i].name);
  assert.deepStrictEqual(entry.value, expected[i].expected, entry.name);
  console.log("PASS Android Release", entry.name);
}
