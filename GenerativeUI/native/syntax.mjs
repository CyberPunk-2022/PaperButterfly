// Match complete tokens. Double-quoted DSL strings and their contents are opaque.
const tokens =
  /"(?:\\[^\r\n]|[^"\\\r\n])*"|'(?:\\[^\r\n]|[^'\\\r\n])*'|[A-Za-z_$][\w$]*|(?:\d+(?:\.\d*)?|\.\d+)(?:[eE][+-]?\d+)?|\s+|[\s\S]/g;

export function normalizeLiterals(source) {
  const pieces = source.match(tokens) ?? [];
  let previous = "",
    output = "",
    depth = 0;
  const fixes = new Set();
  for (let i = 0; i < pieces.length; i++) {
    let token = pieces[i];
    const next = pieces[i + 1]?.trim() || pieces[i + 2];
    const valuePosition = [
      "=",
      "(",
      "[",
      "{",
      ",",
      ":",
      "+",
      "-",
      "*",
      "/",
      "?",
    ].includes(previous);
    if (depth > 0 && token.trim() === "" && token.includes("\n")) {
      token = " ";
      fixes.add("wrapped-expression");
    }
    if (token === "(" || token === "[" || token === "{") depth++;
    if (token === ")" || token === "]" || token === "}") depth--;
    if (token === '"' || token === "'") throw Error("Unclosed string");
    if (token.startsWith("'") && valuePosition) {
      // Translate the delimiter and escaping only. Invalid escapes still fail JSON.parse.
      let json = '"';
      for (let j = 1; j < token.length - 1; j++) {
        const ch = token[j];
        if (ch === "\\") {
          const escaped = token[++j];
          json += escaped === "'" ? "'" : "\\" + escaped;
        } else json += ch === '"' ? '\\"' : ch;
      }
      token = JSON.stringify(JSON.parse(json + '"'));
      fixes.add("quoted-literal");
    } else if (
      token === "," &&
      [")", "]", "}"].includes(next) &&
      !["(", "[", "{", ","].includes(previous)
    ) {
      fixes.add("trailing-comma");
      continue;
    } else if (valuePosition && /^\.\d/.test(token)) {
      token = "0" + token;
      fixes.add("decimal-literal");
    } else if (
      valuePosition &&
      /^\d+\.$/.test(token) &&
      [",", ")", "]", "}"].includes(next)
    ) {
      token += "0";
      fixes.add("decimal-literal");
    } else if (token === "'" || (token.startsWith("'") && !valuePosition)) {
      throw Error("Ambiguous quoted text");
    }
    output += token;
    if (token.trim()) previous = token;
  }
  // Declarations of literal initial state are independent of the root expression.
  const lines = output
    .trim()
    .split(/\r?\n/)
    .filter((line) => line.trim());
  const root = lines.findIndex((line) => /^\s*root\s*=/.test(line));
  if (
    root > 0 &&
    lines.slice(0, root).every((line) => {
      const match = /^\s*\$[A-Za-z_]\w*\s*=\s*(.+)$/.exec(line);
      if (!match) return false;
      try {
        JSON.parse(match[1]);
        return true;
      } catch {
        return false;
      }
    })
  ) {
    output = [
      lines[root],
      ...lines.slice(0, root),
      ...lines.slice(root + 1),
    ].join("\n");
    fixes.add("state-before-root");
  }
  return { source: output, fixes: [...fixes] };
}

// Only unescaped, independent Markdown fence lines start or end a card.
// Offsets retain the entire original message for history, clipboard, and the next turn.
export function cardFences(text) {
  let ordinary,
    current,
    offset = 0;
  const cards = [];
  for (const line of text.match(/[^\n]*(?:\n|$)/g) ?? []) {
    const marker = line.trim();
    if (current) {
      if (marker === "```") {
        cards.push({ body: text.slice(current.start, offset), start: current.start, end: offset, closed: true });
        current = null;
      }
    } else if (ordinary) {
      if (
        marker.length >= ordinary.length &&
        [...marker].every((c) => c === ordinary[0])
      )
        ordinary = null;
    } else if (marker === "```openui-lang") {
      current = { start: offset + line.length };
    } else {
      ordinary = /^(`{3,}|~{3,})/.exec(marker)?.[1];
    }
    offset += line.length;
  }
  if (current) cards.push({ body: text.slice(current.start), start: current.start, end: text.length, closed: false });
  return cards;
}

// The upstream incremental parser may stop after a valid prefix. Never close a fence over
// ignored words, comments, or a line of prose following a complete expression.
export function completeStatements(source) {
  for (const line of source.trim().split(/\r?\n/)) {
    if (!line.trim()) continue;
    const match = /^\s*\$?[A-Za-z_]\w*\s*=\s*(.+)$/.exec(line);
    if (!match) return false;
    let previous = "",
      depth = 0,
      topLevelQuestions = 0;
    for (const token of match[1].match(tokens) ?? []) {
      if (!token.trim()) continue;
      const atom = /^[A-Za-z_$\d"']/.test(token);
      if (
        (atom || token === "@") &&
        (previous === ")" ||
          previous === "]" ||
          previous === "}" ||
          /^[A-Za-z_$\d"']/.test(previous))
      )
        return false;
      if (token === "/" && previous === "/") return false;
      if (token === "(" && [")", "]", "}"].includes(previous)) return false;
      if (
        token === "," &&
        (!depth || ["", "(", "[", "{", ","].includes(previous))
      )
        return false;
      if (["(", "[", "{"].includes(token)) depth++;
      if ([")", "]", "}"].includes(token)) depth--;
      if (!depth && token === "?") topLevelQuestions++;
      if (!depth && token === ":" && --topLevelQuestions < 0) return false;
      previous = token;
    }
    if (
      depth !== 0 ||
      topLevelQuestions !== 0 ||
      (!/^[A-Za-z_$\d"']/.test(previous) && ![")", "]", "}"].includes(previous))
    )
      return false;
  }
  return true;
}

function assertSyntax(ok) {
  if (!ok) throw Error("Invalid argument list");
}
const presentation = new Set([
  "gap",
  "padding",
  "align",
  "justify",
  "size",
  "variant",
  "weight",
  "color",
  "wrap",
  "block",
]);

// Recover skipped optional layout arguments only when the whole literal suffix has
// one ordered assignment. A lone "center" in Row could mean align or justify.
function restorePresentationSlot(args, keys, shape, fixes) {
  const start = args.findIndex(
    (arg, i) =>
      presentation.has(keys[i]) &&
      shape.properties[keys[i]]?.type === "number" &&
      /^"[A-Za-z-]+"$/.test(arg.trim()),
  );
  if (start < 0) return;
  const suffix = args
    .slice(start)
    .map((a) => /^"([A-Za-z-]+)"$/.exec(a.trim())?.[1]);
  if (suffix.some((v) => !v)) return;
  const matches = [];
  function match(index, field, slots) {
    if (matches.length > 1) return;
    if (index === suffix.length) {
      matches.push(slots);
      return;
    }
    for (let i = field; i < keys.length; i++) {
      const key = keys[i];
      if (!presentation.has(key) || shape.required?.includes(key)) break;
      if (shape.properties[key].enum?.includes(suffix[index]))
        match(index + 1, i + 1, [...slots, i]);
    }
  }
  match(0, start + 1, []);
  if (matches.length !== 1) return;
  const slots = matches[0],
    corrected = Array(slots.at(-1) - start + 1).fill("null");
  slots.forEach((slot, i) => {
    corrected[slot - start] = args[start + i];
  });
  args.splice(start, args.length - start, ...corrected);
  fixes.add("optional-presentation-slot");
}
// A lone component may fill a Node[] slot without changing the content or its order.
function isSingleComponent(source, definitions) {
  const pieces = source.match(tokens)?.filter((part) => part.trim());
  if (!pieces || !Object.hasOwn(definitions, pieces[0]) || pieces[1] !== "(")
    return false;
  let depth = 0;
  for (let i = 1; i < pieces.length; i++) {
    if (pieces[i] === "(") depth++;
    if (pieces[i] === ")" && --depth === 0) return i === pieces.length - 1;
  }
  return false;
}

// Some models label optional component arguments. Convert declared property names to
// the upstream positional form so a label can never change the component vocabulary.
export function normalizeArguments(source, definitions, fixes) {
  const stack = [];
  let output = "";
  for (const token of source.match(
    /"(?:\\[^\r\n]|[^"\\\r\n])*"|[A-Za-z_]\w*|[\s\S]/g,
  ) ?? []) {
    if ("([{".includes(token) && token.length === 1) {
      const name =
        token === "(" ? /([A-Za-z_]\w*)\s*$/.exec(output)?.[1] : undefined;
      assertSyntax(stack.length < 20);
      stack.push({ prefix: output + token, name, args: [] });
      output = "";
    } else if (
      token === "," &&
      stack.length &&
      Object.hasOwn(definitions, stack[stack.length - 1].name)
    ) {
      stack[stack.length - 1].args.push(output);
      output = "";
    } else if (token.length === 1 && ")]}".includes(token)) {
      const frame = stack.pop();
      assertSyntax(frame);
      if (Object.hasOwn(definitions, frame.name)) {
        const args = [...frame.args, output];
        const shape = definitions[frame.name];
        const keys = Object.keys(shape.properties);
        const label = /^\s*([A-Za-z_]\w*)\s*(?::|=(?!=))\s*([\s\S]+)$/;
        let positional = args;
        if (args.some((arg) => label.test(arg))) {
          const slots = [];
          let named = false;
          for (const [i, arg] of args.entries()) {
            const entry = label.exec(arg);
            assertSyntax(entry || !named);
            named ||= !!entry;
            const index = entry ? keys.indexOf(entry[1]) : i;
            assertSyntax(
              index >= 0 && index < keys.length && slots[index] == null,
            );
            slots[index] = entry ? entry[2] : arg;
          }
          positional = Array.from(
            { length: slots.length },
            (_, i) => slots[i] ?? "null",
          );
        } else if (fixes)
          restorePresentationSlot(positional, keys, shape, fixes);
        // Models sometimes omit the optional stacked flag before a literal chart height.
        const stacked = keys.indexOf("stacked");
        if (fixes && frame.name === "Chart" && positional === args &&
            args.length === stacked + 1 && keys[stacked + 1] === "height" &&
            /^\d{2,3}$/.test(args[stacked].trim())) {
          positional = [...args.slice(0, stacked), "null", args[stacked]];
          fixes.add("chart-height-slot");
        }
        const size = keys.indexOf("size");
        if (fixes && frame.name === "Text" && /^"(xl|2xl|3xl)"$/.test(positional[size]?.trim())) {
          positional[size] = '"lg"';
          fixes.add("text-size");
        }
        const weight = keys.indexOf("weight");
        if (
          fixes &&
          shape.properties.weight?.enum?.includes("semibold") &&
          positional[weight]?.trim() === '"bold"'
        ) {
          positional[weight] = '"semibold"';
          fixes.add("text-weight");
        }
        if (fixes) {
          for (const [i, argument] of positional.entries()) {
            const field = shape.properties[keys[i]];
            const allowsNodes =
              field &&
              (field.anyOf ?? [field]).some(
                (option) =>
                  option.type === "array" &&
                  option.items &&
                  !Object.keys(option.items).length,
              );
            if (allowsNodes && isSingleComponent(argument, definitions)) {
              positional[i] = "[" + argument + "]";
              fixes.add("single-child-list");
            }
          }
        }
        output = positional.join(",");
      }
      output = frame.prefix + output + token;
    } else output += token;
  }
  assertSyntax(stack.length === 0);
  return output;
}
