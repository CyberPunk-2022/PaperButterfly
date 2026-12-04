import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { copyFileSync, readFileSync, writeFileSync } from "node:fs";
import { resolve } from "node:path";
import { fileURLToPath } from "node:url";
import vm from "node:vm";
import { catalogCases } from "./catalog-cases.mjs";

process.chdir(fileURLToPath(new URL(".", import.meta.url)));
const data = (file) => JSON.parse(readFileSync(file, "utf8"));
const message = data("../../contracts/v1/examples/budget-history-v1.json");
const [intro, card, outro] = message.generativeReply.blocks;
assert.deepStrictEqual(message.generativeReply.blocks.map(({ kind }) => kind), ["markdown", "openui", "markdown"]);
assert.equal(message.text, [intro.fallbackText, card.fallbackText, outro.fallbackText].join("\n\n"));
assert.equal(card.payload.surface.catalogVersion, 1);
const budget = card.payload.surface.program;
const valid = { status: "valid", summary: card.fallbackText, tree: data("budget-tree.json") };
const invalid = { status: "invalid" };
copyFileSync("native-bigint.js", ".build/native-bigint.js");
const suite = [{
  name: "native-bigint",
  bundle: "native-bigint.js",
  input: "9007199254740993",
  expected: { type: "bigint", sum: "9007199254740995" },
}];
for (const bundle of ["budget-legacy.js", "budget-candidate.js"]) {
  suite.push(
    { name: bundle + "/history", bundle, input: budget, expected: valid },
    { name: bundle + "/invalid-state", bundle, input: budget + "\n$sample = 1", expected: invalid },
  );
}
suite.push({ name: "savings", bundle: "probe.js", input: readFileSync("savings.openui", "utf8"), expected: data("expected.json") });
suite.push(...catalogCases());
writeFileSync(".build/suite.json", JSON.stringify(suite));

const simulator = process.argv[2];
const simctl = (args) => execFileSync("xcrun", ["simctl", ...args], { encoding: "utf8" }).trim();
let runtimeRoot;
if (simulator) {
  const sdk = execFileSync("xcrun", ["--sdk", "iphonesimulator", "--show-sdk-path"], { encoding: "utf8" }).trim();
  const arch = process.arch === "arm64" ? "arm64" : "x86_64";
  copyFileSync("Probe.swift", ".build/main.swift");
  execFileSync("xcrun", ["--sdk", "iphonesimulator", "swiftc", "-D", "CATALOG", "-O", "-sdk", sdk,
    "-target", arch + "-apple-ios18.0-simulator", ".build/main.swift", ".build/native/OpenUIComponent.swift", "-o", ".build/OpenUIProbe"]);
  runtimeRoot = simctl(["getenv", simulator, "SIMULATOR_ROOT"]);
}
for (const { name, bundle, input, expected } of suite) {
  const path = resolve(".build", bundle);
  const context = vm.createContext({});
  vm.runInContext(readFileSync(path, "utf8"), context);
  assert.deepStrictEqual(JSON.parse(context.OpenUIProbe.run(input)), expected, "Node: " + name);
  if (simulator) {
    const inputFile = resolve(".build", name.replace("/", "-") + ".openui");
    writeFileSync(inputFile, input);
    const output = simctl(["spawn", simulator, "/usr/bin/sandbox-exec", "-p", "(version 1)(allow default)(deny network*)",
      "/usr/bin/env", "DYLD_ROOT_PATH=" + runtimeRoot, resolve(".build/OpenUIProbe"), path, inputFile,
      ...(bundle === "catalog-probe.js" ? ["catalog"] : [])]);
    assert.deepStrictEqual(JSON.parse(output), expected, "iOS: " + name);
  }
  console.log("PASS", simulator ? "Node + iOS" : "Node", name);
}
