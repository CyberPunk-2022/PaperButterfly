import assert from "node:assert/strict";
import { mkdirSync, readFileSync, writeFileSync } from "node:fs";

const upstream = new URL("../../contracts/openui/upstream/", import.meta.url);
const output = new URL("./.build/native/", import.meta.url);
const rows = new Map();
for (const filename of ["spec.json", "chess-spec.json", "coach-spec.json"]) {
  const spec = JSON.parse(readFileSync(new URL(filename, upstream)));
  for (const name of Object.keys(spec.components)) {
    const definition = spec.schema.$defs[name];
    const row = { name, props: Object.keys(definition.properties), required: definition.required ?? [] };
    if (rows.has(name)) assert.deepStrictEqual(row, rows.get(name), name);
    rows.set(name, row);
  }
}
const entries = [...rows.values()];
const args = (names) => names.map((name) => JSON.stringify(name)).join(", ");
const header = "// Generated from contracts/openui/upstream by generate-native-catalog.mjs.\n";
mkdirSync(output, { recursive: true });
writeFileSync(new URL("OpenUIComponent.swift", output), header + `enum OpenUIComponent: String {
${entries.map(({ name }) => '    case `' + name[0].toLowerCase() + name.slice(1) + '` = "' + name + '"').join("\n")}

    var fields: (ordered: [String], required: Set<String>) {
        switch self {
${entries.map(({ name, props, required }) => '        case .' + name[0].toLowerCase() + name.slice(1) + ': return ([' + args(props) + '], [' + args(required) + '])').join("\n")}
        }
    }
}
`);
writeFileSync(new URL("OpenUIComponent.kt", output), header + `package com.xhyyxl.paperbutterfly.openui

enum class OpenUIComponent(val ordered: List<String>, val required: Set<String>) {
${entries.map(({ name, props, required }) => '    ' + name + '(listOf(' + args(props) + '), setOf(' + args(required) + '))').join(",\n")}
}
`);
