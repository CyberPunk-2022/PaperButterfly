import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import { readFileSync } from "node:fs";

const dir = new URL("../../contracts/openui/", import.meta.url);
const read = (path) => readFileSync(new URL(path, dir), "utf8");
const catalogs = [
  ["main", "spec", "9dbf36e4b038f9f204c69e829049b15e7329b050cd24548974c5d5935847d448", 55, 59],
  ["chess", "chess-spec", "0ac55a2c210469663c3239fd6c78562a6b892fb38c1d43740fd6b6e63342ddf5", 60, 66],
  ["coach", "coach-spec", "44886d287fa42f1b898e3d20099654dcb3d1675df02bce977df34ad6848276fe", 60, 64],
];

function collectComponents(value, names) {
  if (!value || typeof value !== "object") return;
  if (typeof value.name === "string" && value.props) names.add(value.name);
  for (const item of Object.values(value)) collectComponents(item, names);
}

export function catalogCases() {
  const cases = [];
  const components = new Set();
  const functions = new Set();
  const actions = new Set();
  let base;
  for (const [domain, filename, hash, componentCount, functionCount] of catalogs) {
    const raw = read("upstream/" + filename + ".json");
    assert.equal(createHash("sha256").update(raw).digest("hex"), hash, filename);
    const spec = JSON.parse(raw);
    base ??= spec;
    assert.equal(spec.root, "Col");
    assert.equal(Object.keys(spec.components).length, componentCount);
    assert.equal(Object.keys(spec.functions).length, functionCount);
    assert.deepStrictEqual(Object.keys(spec.actions), ["CopyToClipboard"]);
    for (const [table, definitions, union] of [
      ["components", spec.schema.properties, components],
      ["functions", spec.schema.functions, functions],
      ["actions", spec.schema.actions, actions],
    ]) {
      assert.deepStrictEqual(new Set(Object.keys(spec[table])), new Set(Object.keys(definitions)));
      for (const name of Object.keys(base[table])) {
        assert.deepStrictEqual(spec[table][name], base[table][name], domain + "/" + name);
        const schemaPart = table === "components" ? "$defs" : table;
        assert.deepStrictEqual(spec.schema[schemaPart][name], base.schema[schemaPart][name], name);
      }
      for (const name of Object.keys(definitions)) union.add(name);
    }
    const covered = new Set();
    for (const fixture of domain === "main" ? ["main"] : ["main", domain]) {
      const expected = JSON.parse(read("examples/" + fixture + "-tree.json"));
      collectComponents(expected, covered);
      const program = read("examples/" + fixture + ".openui");
      cases.push({ name: "catalog/" + domain + "-" + fixture, bundle: "catalog-probe.js",
        input: JSON.stringify({ root: spec.root, schema: spec.schema, program }), expected });
    }
    assert.deepStrictEqual(covered, new Set(Object.keys(spec.components)), domain + " snapshot coverage");
  }
  assert.deepStrictEqual([components.size, functions.size, actions.size], [65, 71, 1]);
  return cases;
}
