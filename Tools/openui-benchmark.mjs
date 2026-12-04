// Compare the same questions with the prompt and JavaScript bundle shipped by both apps.
import { execFileSync } from "node:child_process";
import { createHash } from "node:crypto";
import { mkdtempSync, readFileSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { fileURLToPath } from "node:url";
import { runInNewContext } from "node:vm";
import { parseArgs } from "node:util";

const { values: args } = parseArgs({
  options: {
    replay: { type: "string", multiple: true },
  },
});
if (!args.replay?.length) throw Error("Use --replay capture.json");
const root = new URL("../", import.meta.url);
const load = (path) => JSON.parse(readFileSync(new URL(path, root)));
const suites = {
  general: load("contracts/openui/examples/model-quality-cases.json"),
  analysis: load("contracts/openui/examples/implicit-analysis-cases.json"),
};
function casesFor(suite) {
  if (!Object.hasOwn(suites, suite))
    throw Error("Unknown case suite: " + suite);
  return suites[suite];
}
const dir = mkdtempSync(join(tmpdir(), "paperbutterfly-benchmark-"));
let host, prompt;
try {
  execFileSync(process.execPath, [
    fileURLToPath(new URL("GenerativeUI/native/build.mjs", root)),
    dir,
  ]);
  const context = {};
  runInNewContext(
    readFileSync(join(dir, "openui-runtime.js"), "utf8"),
    context,
  );
  host = context.PaperButterflyOpenUI;
  prompt = readFileSync(join(dir, "openui-prompt.txt"), "utf8");
} finally {
  rmSync(dir, { recursive: true, force: true });
}
const hash = createHash("sha256").update(prompt).digest("hex");
const settings = {
  temperature: 0,
  seed: 7,
  context: 4096,
  maxOutputTokens: 768,
  think: false,
};
const evalProgram = (program, changes = {}, repair = true) =>
  JSON.parse(host.run(JSON.stringify({ program, changes, repair })));
function nodes(value, output = []) {
  if (value && typeof value === "object") {
    if (value.name && value.props) output.push(value);
    for (const child of Object.values(value)) nodes(child, output);
  }
  return output;
}
function numbers(text) {
  return (
    text.replace(/(\d),(?=\d{3}(?:\D|$))/g, "$1").match(/-?\d+(?:\.\d+)?/g) ??
    []
  ).map(Number);
}
function amounts(text, expected) {
  return numbers(text).some((value) => Math.abs(value - expected) < 0.011);
}
function fulfills(sample, text, cards) {
  const parts = cards.flatMap((c) => nodes(c.result.tree));
  if (sample.expect === "card") {
    return (
      (sample.requires ?? []).every((name) =>
        parts.some((n) => n.name === name),
      ) &&
      (!sample.requiresAny ||
        sample.requiresAny.some((name) =>
          parts.some((n) => n.name === name),
        )) &&
      !(sample.forbid ?? []).some((name) =>
        parts.some((n) => n.name === name),
      ) &&
      (!sample.seriesValues ||
        parts.some(
          (n) =>
            n.name === "Chart" &&
            n.props.type === sample.chart &&
            n.props.series.some(
              (key) =>
                JSON.stringify(n.props.data.map((row) => row[key])) ===
                JSON.stringify(sample.seriesValues),
            ),
        )) &&
      (sample.values ?? []).every((value) => text.includes(value)) &&
      (!sample.chart ||
        parts.some((n) => n.name === "Chart" && n.props.type === sample.chart))
    );
  }
  if (sample.expect === "donut") {
    const chart = parts.find(
      (n) => n.name === "Chart" && n.props.type === "donut",
    )?.props;
    return (
      chart?.format === "percent" &&
      [40, 60].every((v) => chart.data.some((r) => r[chart.series[0]] === v)) &&
      parts.some(
        (n) =>
          n.name === "Button" &&
          n.props.label === "解释占比" &&
          n.props.plan?.some((s) => s.type === "send"),
      )
    );
  }
  for (const { program, result } of cards) {
    const list = nodes(result.tree);
    if (sample.expect === "form") {
      const field = list.find(
        (n) => n.name === "Input" && n.props.type === "number",
      )?.props;
      if (
        !field ||
        field.value !== 2 ||
        !field.rules?.required ||
        field.rules.min !== 1 ||
        field.rules.max !== 10 ||
        !list.some((n) => n.name === "Form")
      )
        continue;
      const tapped = (value) =>
        nodes(evalProgram(program, { [field.binding]: value })?.tree).find(
          (n) => n.name === "Button" && n.props.label === "提交人数",
        )?.props;
      const valid = tapped(5);
      if (
        !valid?.formError &&
        valid?.plan?.some(
          (s) =>
            s.type === "send" &&
            s.text.includes(JSON.stringify({ [field.binding.slice(1)]: 5 })),
        ) &&
        tapped(null)?.formError
      )
        return true;
    } else if (sample.expect === "reactive") {
      const slider = list.find((n) => n.name === "Slider")?.props;
      const chart = list.find((n) => n.name === "Chart")?.props;
      if (!slider || !chart) continue;
      const step = slider.step ?? 1,
        changed = slider.value + step;
      if (changed > slider.max) continue;
      const next = evalProgram(program, { [slider.binding]: changed });
      const changedChart = nodes(next?.tree).find(
        (n) => n.name === "Chart",
      )?.props;
      const initialAmount = 16000;
      const nextAmount = 10000 + 2000 * changed;
      if (
        changedChart &&
        JSON.stringify(chart.data) !== JSON.stringify(changedChart.data) &&
        amounts(result.summary, initialAmount) &&
        amounts(next.summary, nextAmount)
      )
        return true;
    }
  }
  return false;
}
function grade(sample, row) {
  if (!row || row.prompt !== sample.prompt)
    throw Error("Missing or mismatched case " + sample.id);
  if (row.error || !row.text?.trim())
    return { id: sample.id, status: "request-error" };
  const original = row.text,
    text =
      row.finish === "stop" ? host.closeCompletedFence(original) : original;
  const fences = host.cardFences(text);
  if (sample.expect === "text")
    return {
      id: sample.id,
      status: fences.length ? "unexpected-card" : "text",
    };
  if (!fences.length) return { id: sample.id, status: "missing-card" };
  if (fences.some((f) => !f.closed))
    return { id: sample.id, status: "unclosed" };
  if (fences.length > 8) return { id: sample.id, status: "invalid" };
  const cards = fences.map((f) => ({
    program: f.body,
    result: evalProgram(f.body),
  }));
  if (cards.some((c) => !c.result)) return { id: sample.id, status: "invalid" };
  let visible = text;
  for (const f of fences) visible = visible.replace(f.body, "");
  visible += "\n" + cards.map((c) => c.result.summary).join("\n");
  const fixes = [...new Set(cards.flatMap((c) => c.result.repairs))];
  if (original !== text) fixes.push("fence");
  const before =
    original === text &&
    cards.every((c) => evalProgram(c.program, {}, false) != null);
  return {
    id: sample.id,
    status: fulfills(sample, visible, cards) ? "matched" : "content-mismatch",
    before,
    fixes,
  };
}
function score(capture) {
  const cases = casesFor(capture.suite ?? "general");
  const capturedHash =
    capture.systemPrompt == null
      ? hash
      : createHash("sha256").update(capture.systemPrompt).digest("hex");
  if (capture.promptSha256 !== capturedHash)
    throw Error("The recorded prompt does not match its SHA-256 digest");
  if (
    capture.rows.length !== cases.length ||
    new Set(capture.rows.map((r) => r.id)).size !== cases.length
  )
    throw Error("Incomplete or duplicate case IDs");
  for (const [k, v] of Object.entries(settings))
    if (capture.settings?.[k] !== v)
      throw Error("Generation settings differ: " + k);
  const rows = cases.map((c) =>
    grade(
      c,
      capture.rows.find((r) => r.id === c.id),
    ),
  );
  const wanted = cases.filter((c) => c.expect !== "text").length,
    plain = cases.length - wanted;
  const count = (status) => rows.filter((r) => r.status === status).length;
  const native = count("matched") + count("content-mismatch");
  const strict = rows.filter((r) => r.before).length;
  return {
    model: capture.model,
    suite: capture.suite ?? "general",
    promptSha256: capture.promptSha256,
    currentPrompt: capture.promptSha256 === hash,
    cases: rows.length,
    expectedCards: wanted,
    expectedText: plain,
    renderedBeforeRepair: strict,
    rendered: native,
    meetsContent: count("matched"),
    plainTextCorrect: count("text"),
    pass:
      native / wanted >= 0.95 &&
      count("matched") === wanted &&
      count("text") === plain,
    rows,
  };
}

for (const file of args.replay) {
  const input = JSON.parse(readFileSync(file));
  for (const capture of Array.isArray(input) ? input : [input])
    console.log(JSON.stringify(score(capture)));
}
