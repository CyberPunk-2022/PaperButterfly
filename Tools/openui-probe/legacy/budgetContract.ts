import { createParser, type ElementNode } from "@openuidev/lang-core";
import { budgetComponents, budgetLibrary } from "./budgetCatalog";

const parser = createParser(budgetLibrary.toJSONSchema(), "Card");

type Validation = { status: "valid"; summary: string } | { status: "pending" | "invalid" };

// Guard every source line, including declarations outside the rendered root.
// The locked upstream parser checks component references and materializes props.
function acceptsSyntax(program: string) {
  if (!program || program.length > 8_192) return false;
  const code = program.replace(/"(?:\\[^\r\n]|[^"\\\r\n])*"/g, '""');
  if (/[^A-Za-z0-9_\s=(),:[\]{}."-]/.test(code) || /\b(?:__proto__|prototype|constructor)\b/.test(code)) {
    return false;
  }
  const calls = [...code.matchAll(/\b([A-Za-z_][A-Za-z0-9_]*)\s*\(/g)];
  if (calls.length > 9 || calls.some(([, name], index) => !Object.hasOwn(budgetComponents, name) || (name === "Card" && index !== 0))) {
    return false;
  }

  let depth = 0;
  for (const token of code.replace(/""/g, "")) {
    if ("([{".includes(token)) depth++;
    if (")]}".includes(token)) depth--;
    if (depth > 8 || depth < 0) return false;
  }
  if (depth !== 0) return false;

  const lines = code.split(/\r?\n/).filter((line) => line.trim());
  const names = lines.map((line, index) => {
    const match = /^\s*([A-Za-z_][A-Za-z0-9_]*)\s*=\s*([A-Za-z_][A-Za-z0-9_]*)\s*\((.*)\)\s*$/.exec(line);
    if (!match) return undefined;
    const [, name, component, args] = match;
    if (index === 0) return component === "Card" && /^\s*\[.*\]\s*$/.test(args) ? name : undefined;

    // Only the root may reference other components. This also bounds reference expansion before parsing.
    const literalArgs = args.replace(/\b(?:label|value|icon)\s*:/g, "");
    return /[A-Za-z_]/.test(literalArgs) ? undefined : name;
  });
  return names[0] === "root" && names.length <= 9 && names.every(Boolean) && new Set(names).size === names.length;
}

function summarize(child: ElementNode): string | undefined {
  switch (child.typeName) {
    case "TextContent": {
      const result = budgetComponents.TextContent.props.safeParse(child.props);
      return result.success ? result.data.text : undefined;
    }
    case "StatTiles": {
      const result = budgetComponents.StatTiles.props.safeParse(child.props);
      if (!result.success) return undefined;
      const { items } = result.data;
      if (new Set(items.map(({ label }) => label)).size !== items.length) return undefined;
      return items.map(({ label, value }) => `${label} ${value}`).join(" · ");
    }
    case "PieChart": {
      const result = budgetComponents.PieChart.props.safeParse(child.props);
      if (!result.success) return undefined;
      const { labels, values } = result.data;
      if (labels.length !== values.length || new Set(labels).size !== labels.length || !values.some((value) => value > 0)) {
        return undefined;
      }
      return labels.join(" · ");
    }
    default:
      return undefined;
  }
}

export function validateBudget(program: string, streaming: boolean): Validation {
  if (!acceptsSyntax(program)) return { status: "invalid" };
  const result = parser.parse(program);
  if (result.queryStatements.length || result.mutationStatements.length || Object.keys(result.stateDeclarations).length) {
    return { status: "invalid" };
  }
  if (!streaming && (result.meta.incomplete || result.meta.errors.length || result.meta.unresolved.length)) {
    return { status: "invalid" };
  }

  const children = result.root?.typeName === "Card" ? result.root.props.children : null;
  if (!Array.isArray(children) || !children.length) return { status: streaming ? "pending" : "invalid" };
  if (children.length > 8) return { status: "invalid" };
  const summaries: string[] = [];
  for (const child of children) {
    if (streaming && child == null) continue;
    if (child?.type !== "element") return { status: "invalid" };
    const summary = summarize(child);
    if (summary === undefined) return { status: "invalid" };
    summaries.push(summary);
  }
  return summaries.length === 0 ? { status: streaming ? "pending" : "invalid" } : {
    status: "valid",
    summary: summaries.join("\n"),
  };
}
