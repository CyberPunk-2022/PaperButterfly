// Archived raw Android messages sometimes contain only the old fence. Read its display
// strings without loading a component catalog, executing a program, or constructing a view.
const identifier = /^[A-Za-z_]\w*$/;
const leaf = /^(TextContent|StatTiles|PieChart)\s*\(([\s\S]*)\)$/;
const label = (value: unknown): value is string =>
  typeof value === "string" && value.length > 0 && value.length <= 160;

function leafText(source: string): string | undefined {
  const match = leaf.exec(source);
  if (!match) return;
  // The three historical record keys were often unquoted. Leave quoted text opaque.
  const literal = match[2].replace(
    /"(?:\\.|[^"\\])*"|\b(label|value|icon)(?=\s*:)/g,
    (token, key: string | undefined) => (key ? JSON.stringify(key) : token),
  );
  const [first, second] = JSON.parse("[" + literal + "]") as unknown[];
  switch (match[1]) {
    case "TextContent":
      return label(first) ? first : undefined;
    case "StatTiles":
      if (
        Array.isArray(first) &&
        first.length &&
        first.length <= 6 &&
        first.every((item) => item && label(item.label) && label(item.value))
      ) {
        return first.map((item) => item.label + " " + item.value).join(" · ");
      }
      break;
    case "PieChart":
      if (
        Array.isArray(first) &&
        first.length &&
        first.length <= 8 &&
        first.every(label) &&
        Array.isArray(second) &&
        second.length === first.length &&
        second.every(Number.isFinite)
      )
        return first.join(" · ");
  }
}

export function legacySummary(source: string): string | null {
  if (typeof source !== "string" || source.length > 8192) return null;
  const [root, ...lines] = source
    .trim()
    .split(/\r?\n/)
    .map((line) => line.trim())
    .filter(Boolean);
  const match = /^root\s*=\s*Card\s*\(\s*\[([\s\S]*)\]\s*\)$/.exec(root ?? "");
  if (!match || lines.length > 8) return null;
  try {
    const definitions = new Map<string, string>();
    for (const line of lines) {
      const assignment = /^([A-Za-z_]\w*)\s*=\s*(.+)$/.exec(line);
      if (
        !assignment ||
        definitions.has(assignment[1]) ||
        assignment[1] === "root"
      )
        return null;
      const text = leafText(assignment[2]);
      if (!text) return null;
      definitions.set(assignment[1], text);
    }
    // Split top-level children only. Commas and parentheses inside quoted labels are data.
    const children: string[] = [];
    let child = "",
      depth = 0;
    for (const token of match[1].match(/"(?:\\.|[^"\\])*"|[\s\S]/g) ?? []) {
      if (token === "(") depth++;
      if (token === ")") depth--;
      if (depth < 0 || depth > 1) return null;
      if (token === "," && depth === 0) {
        children.push(child.trim());
        child = "";
      } else child += token;
    }
    children.push(child.trim());
    if (depth || children.length > 8) return null;
    const text = children.map((value) =>
      identifier.test(value) ? definitions.get(value) : leafText(value),
    );
    return text.every((value) => typeof value === "string")
      ? text.join("\n")
      : null;
  } catch {
    return null;
  }
}
