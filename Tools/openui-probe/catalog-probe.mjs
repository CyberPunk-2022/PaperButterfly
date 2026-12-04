import { createParser } from "@openuidev/lang-core";

// Strip parser bookkeeping while preserving every positional argument and binding.
function snapshot(value) {
  if (Array.isArray(value)) return value.map(snapshot);
  if (!value || typeof value !== "object") return value;
  if (value.type === "element") return { name: value.typeName, props: snapshot(value.props) };
  if (value.k === "StateRef") return { state: value.n };
  return Object.fromEntries(Object.entries(value).map(([key, item]) => [key, snapshot(item)]));
}

export function run(input) {
  const { schema, root, program } = JSON.parse(input);
  const { root: tree, meta } = createParser(schema, root).parse(program);
  if (!tree || meta.incomplete || meta.errors.length || meta.unresolved.length || meta.orphaned.length) {
    throw new Error(JSON.stringify(meta));
  }
  return JSON.stringify(snapshot(tree));
}
