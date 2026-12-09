import { addMobileChartLayout, names } from "./catalog.mjs";
import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { mkdtempSync, readFileSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { test, after } from "node:test";
import { runInNewContext } from "node:vm";
import { fileURLToPath } from "node:url";

const assets = mkdtempSync(join(tmpdir(), "paperbutterfly-openui-"));
after(() => rmSync(assets, { recursive: true, force: true }));
execFileSync(process.execPath, [
  fileURLToPath(new URL("build.mjs", import.meta.url)),
  assets,
]);
const host = {};
runInNewContext(readFileSync(join(assets, "openui-runtime.js"), "utf8"), host);
const evaluate = (program, changes = {}, repair = true) =>
  JSON.parse(host.PaperButterflyOpenUI.run(JSON.stringify({ program, changes, repair })));

test("English prompt bundles and repair instructions match every mobile profile", () => {
  for (const domain of ["", "-chess", "-coach", "-xiangqi"]) {
    for (const profile of ["", "-offline", "-no-search"]) {
      const prefix = "openui" + domain + profile;
      const chinese = readFileSync(join(assets, prefix + "-prompt.txt"), "utf8");
      const english = readFileSync(join(assets, prefix + "-en-prompt.txt"), "utf8");
      assert.match(chinese, /生成式界面已开启/);
      assert.match(english, /Generative UI is enabled/);
      const plan = JSON.parse(host.PaperButterflyOpenUI.run(JSON.stringify({
        cardRepair: { program: 'root = Text("Price", colour:"muted")', prompt: english, language: "en" },
      })));
      assert.match(plan.instructions, /Repair an OpenUI Lang card/);
      assert.match(plan.instructions, /^Text\(text:/m);
    }
  }
});

test("requests one scoped repair for a rejected card and verifies the replacement", () => {
  const run = (request) => JSON.parse(host.PaperButterflyOpenUI.run(JSON.stringify(request)));
  const prompt = readFileSync(join(assets, "openui-offline-prompt.txt"), "utf8");
  const program = 'root = Col([Text("票价 ¥120", colour:"muted")])';
  const good = 'root = Col([Text("票价 ¥120", color:"muted")])';
  const fence = (body) => "\x60\x60\x60openui-lang\n" + body + "\n\x60\x60\x60";
  const text = "🦋 前文\n" + fence(program) + "\n中段\n" + fence(program) + "\n尾段";
  const plan = run({ repairReply: { text, prompt } });
  assert.match(plan.instructions, /^Text\(text:/m);
  assert.doesNotMatch(plan.instructions, /^Map\(/m);
  const input = JSON.parse(plan.input);
  assert.equal(input.issues[0].code, "invalid-arguments");
  assert.equal(input.program, program + "\n");
  assert.equal(text.slice(plan.start, plan.end), program + "\n");
  const check = (reply) => run({ checkRepair: { program, reply, prompt } });
  assert.equal(check(fence(good)).program, good);
  assert.equal(check(fence(good) + "\n附加正文"), null);
  assert.equal(check('root = Col([Text("票价 ¥120"), Button("继续")])'), null);
  assert.equal(check('root = Col([Text("票价 ¥120"), Image("https://example.com/a.png")])'), null);
  assert.equal(run({ repairReply: { text: fence(good), prompt } }), null);
  assert.equal(run({ repairReply: { text: fence('root = Col([Query("tool")])'), prompt } }), null);
  assert.equal(run({ repairReply: { text: "\x60\x60\x60openui-lang\n" + program, prompt } }), null);
  const unknown = run({ cardRepair: { program: 'root = Col([Unknown("票价 ¥120")])', prompt } });
  assert.deepEqual(JSON.parse(unknown.input).issues, [{ code: "unknown-call", detail: "Unknown" }]);
});

test("renders real model chart keys and named optional fields without changing literal text", () => {
  const result = evaluate(
    'root = Col([Chart("bar", [{name:"甲店", 总价:44}, {name:"乙店", 总价:23}], "name", ["总价"]), Text("示例 {总价:44}", weight:"semibold")])',
  );
  const [chart, caption] = result.tree.props.children;
  assert.equal(chart.props.data[1].总价, 23);
  assert.equal(caption.props.weight, "semibold");
  assert.equal(caption.props.text, "示例 {总价:44}");
  assert.match(result.summary, /甲店 · 总价 44/);
});

test("recomputes and resets the actual upstream savings program", () => {
  const program = readFileSync(
    new URL("../../Tools/openui-probe/savings.openui", import.meta.url),
    "utf8",
  );
  for (const [changes, points, balance] of [
    [{}, 31, 460806.76],
    [{ $years: 10 }, 11, 94111.23],
    [{ $years: 10, $rate: 0 }, 11, 70000],
  ]) {
    const tree = evaluate(program, changes);
    const chart = tree.tree.props.children.find(
      (node) => node.name === "Chart",
    );
    assert.equal(chart.props.data.length, points);
    assert.ok(Math.abs(chart.props.data.at(-1).Balance - balance) < 0.01);
  }
});

test("invalid controls and recursive declarations produce a text fallback", () => {
  for (const program of [
    'root = Col([Select($v, [{label:"Bad"}])])\n$v = "A"',
    "root = Col([Slider($v, 0, 10, 0.0001)])\n$v = 1",
    'root = Col([Text("a", bogus:"red")])',
    'root = Col([{"name":"Icon"}])',
    "root = Col([a])\na = Col([a])",
    'root = Col([Button("Open", @OpenUrl("file:///tmp/test"))])',
  ])
    assert.equal(evaluate(program), null, program);
});

test("reads a saved v1 budget as text and excludes its component names from the model request", () => {
  const old = JSON.parse(
    readFileSync(
      new URL(
        "../../contracts/v1/examples/budget-history-v1.json",
        import.meta.url,
      ),
    ),
  );
  const card = old.generativeReply.blocks.find(
    (block) => block.kind === "openui",
  );
  const program = card.payload.surface.program;
  assert.equal(evaluate(program), null);
  assert.equal(host.PaperButterflyOpenUI.legacySummary(program), card.fallbackText);
  const prompt = readFileSync(join(assets, "openui-prompt.txt"), "utf8");
  assert.match(prompt, /Chart\(/);
  assert.doesNotMatch(prompt, /TextContent|StatTiles|```widget/);
});

test("all three upstream catalogs have an isolated chat case, and every enabled component reaches the native tree", () => {
  const load = (path) =>
    JSON.parse(readFileSync(new URL(path, import.meta.url)));
  const cases = load("../../contracts/openui/examples/native-chat-cases.json");
  const union = new Set(
    ["spec", "chess-spec", "coach-spec"].flatMap((file) =>
      Object.keys(
        load("../../contracts/openui/upstream/" + file + ".json").components,
      ),
    ),
  );
  for (const name of Object.keys(
    load("../../contracts/openui/extensions/xiangqi.json").components,
  ))
    union.add(name);
  assert.equal(cases.length, union.size);
  assert.deepEqual(new Set(cases.map((row) => row.name)), union);
  function contains(value, name) {
    return (
      value &&
      typeof value === "object" &&
      (value.name === name ||
        Object.values(value).some((n) => contains(n, name)))
    );
  }
  for (const row of cases) {
    const result = evaluate(row.program);
    if (names.includes(row.name))
      assert.ok(contains(result?.tree, row.name), row.name);
    else assert.equal(result, null, row.name);
  }
});

const fixture = (name) =>
  JSON.parse(
    readFileSync(
      new URL(
        "../../contracts/openui/examples/" + name + ".json",
        import.meta.url,
      ),
    ),
  );
const variants = fixture("native-chat-variants");
const control = (name, changes) =>
  evaluate(variants.find((v) => v.name === name).program, changes).tree.props
    .children;

test("every parameter advertised in the app prompt has a runnable example", async () => {
  const { createParser } = await import("@openuidev/lang-core");
  const specs = ["spec", "chess-spec", "coach-spec"].map((file) =>
    JSON.parse(
      readFileSync(
        new URL(
          "../../contracts/openui/upstream/" + file + ".json",
          import.meta.url,
        ),
      ),
    ),
  );
  specs.push(
    JSON.parse(
      readFileSync(
        new URL(
          "../../contracts/openui/extensions/xiangqi.json",
          import.meta.url,
        ),
      ),
    ),
  );
  const schema = { ...specs[0].schema };
  for (const key of ["properties", "$defs", "functions"])
    schema[key] = Object.assign({}, ...specs.map((s) => s.schema[key]));
  const spec = {
    schema,
    components: Object.assign({}, ...specs.map((s) => s.components)),
  };
  addMobileChartLayout(spec);
  const prompt = ["", "-chess", "-coach", "-xiangqi"].flatMap((group) =>
    readFileSync(join(assets, "openui" + group + "-prompt.txt"), "utf8").split(
      "\n",
    ),
  );
  const parser = createParser(schema),
    observed = new Map();
  function record(value) {
    if (!value || typeof value !== "object") return;
    if (value.type === "element") {
      const params = observed.get(value.typeName) ?? new Set();
      for (const [key, arg] of Object.entries(value.props))
        if (arg != null) params.add(key);
      observed.set(value.typeName, params);
    }
    for (const child of Object.values(value)) record(child);
  }
  for (const { name, program } of [
    ...fixture("native-chat-cases").filter((row) => names.includes(row.name)),
    ...variants,
    { name: "Ranking Chart", program: 'root = Chart("bar", [{name:"A", value:12}], "name", ["value"], null, null, null, "ranking")' },
  ]) {
    assert.ok(evaluate(program)?.tree, name);
    record(parser.parse(program).root);
  }
  const missing = [];
  for (const name of names) {
    assert.ok(
      prompt.includes(spec.components[name].signature + " — " + spec.components[name].description),
      name,
    );
    for (const key of Object.keys(spec.schema.$defs[name].properties))
      if (!observed.get(name)?.has(key)) missing.push(name + "." + key);
  }
  assert.deepEqual(missing, []);
});

test("numeric input, scoped field submission, and inert action plans", () => {
  const valid = control("NumericForm", { $count: 5 });
  const send = valid.find((n) => n.props.label === "提交人数").props;
  assert.deepEqual(send.plan, [
    { type: "send", text: '提交人数\n{"count":5}' },
  ]);
  for (const [value, error] of [
    [null, "必填"],
    [11, "最大值"],
  ]) {
    const fields = control("NumericForm", { $count: value });
    assert.equal(fields.find((n) => n.name === "Input").props.value, value);
    assert.ok(
      fields.find((n) => n.name === "Button").props.formError.includes(error),
    );
  }
  const [_, increase, copy, open, followup] = control("Actions", { $n: 6 });
  assert.deepEqual(increase.props.plan, [
    { type: "set", target: "$n", value: 7 },
  ]);
  assert.deepEqual(copy.props.plan, [{ type: "copy", text: "北京行程" }]);
  assert.deepEqual(open.props.plan, [
    { type: "open", text: "https://example.org" },
  ]);
  assert.deepEqual(followup.props.plan, [{ type: "send", text: "介绍返程" }]);
  const forms = evaluate(
    'root = Col([Form([Input($v,"值"),Button("提交")]),Button("继续")])\n$v = "北京"',
  ).tree.props.children;
  assert.equal(
    forms[0].props.children[1].props.plan[0].text,
    '提交\n{"v":"北京"}',
  );
  assert.equal(forms[1].props.plan[0].text, "继续");
});

test("mixed content and arbitrary table data stay distinct from native nodes", () => {
  const [_, inline, table] = control("Inline");
  assert.equal(inline.props.text[0].name, "Icon");
  assert.ok(inline.props.text[0].props.glyph);
  assert.equal(table.props.rows[0][1].name, "Badge");
  const object = evaluate(
    'root = Table(["数据"], [[{name:"Chart", props:{}}], [true], [null]])',
  );
  assert.deepEqual(object.tree.props.rows, [
    ['{"name":"Chart","props":{}}'],
    ["true"],
    [""],
  ]);
  assert.equal(
    evaluate('root = Slider($n,0,5,1,"值","",[{value:3}])\n$n = 2'),
    null,
  );
  for (const name of ["Pie", "Donut", "Scatter", "StackedBar", "StackedArea"]) {
    const chart = control(name).find((n) => n.name === "Chart").props;
    if (name.startsWith("Stacked")) assert.equal(chart.stacked, true);
    if (name === "Donut") assert.equal(chart.format, "percent");
    if (name === "Scatter")
      assert.deepEqual(
        chart.data.map((r) => r[chart.x]),
        [1, 2, 9],
      );
  }
});

test("decodes the DeepSeek named arguments from the Android chat request", () => {
  const result = evaluate(
    'root = Card([Title("花费占比"), Chart("donut", [{name:"交通", 金额:40}, {name:"住宿", 金额:60}], "name", ["金额"], "percent"), Caption("单位：元（共 100 元）"), Button("解释占比", variant="soft", block=true)], variant="outline")',
  );
  const card = result.tree.props;
  assert.equal(card.variant, "outline");
  const button = card.children.at(-1).props;
  assert.equal(button.variant, "soft");
  assert.equal(button.block, true);
  assert.equal(button.plan[0].text, "解释占比");
  const condition = evaluate('root = Text("x",italic: $n == 3)\n$n = 3');
  assert.equal(condition.tree.props.italic, true);
});

test("repairs only complete DSL and preserves its text literals", () => {
  const rt = host.PaperButterflyOpenUI;
  for (const row of fixture("syntax-recovery")) {
    const text = "说明\n```openui-lang\n" + row.body;
    const closed = rt.closeCompletedFence(text);
    assert.equal(closed, row.summary == null ? text : text + "\n```", row.name);
    assert.equal(rt.closeCompletedFence(closed), closed, row.name);
    assert.equal(evaluate(row.body)?.summary ?? null, row.summary, row.name);
  }
  for (const ch of ["行", "🚉"]) {
    const overLimit = 'root = Text("' + ch.repeat(2800) + '")';
    assert.equal(evaluate(overLimit), null);
    assert.equal(rt.canRecoverProgram(overLimit), false);
  }
  const text = '正文\n````markdown\n```openui-lang\nroot = Text("示例")';
  assert.equal(rt.closeCompletedFence(text), text);
  assert.equal(rt.cardFences(text).length, 0);
  const multi =
    '前文\n```openui-lang\nroot = Text("一")\n```\n中间\n```openui-lang\nroot = Text("二")';
  assert.equal(rt.closeCompletedFence(multi), multi + "\n```");
  assert.equal(
    rt.closeCompletedFence(multi + "\n不要补全"),
    multi + "\n不要补全",
  );
});

test("recovers observed presentation shorthands without guessing ambiguous slots or changing user content", () => {
  const result = evaluate('root = Row([Text("bold",weight:"bold")],"between")');
  assert.equal(result.tree.props.justify, "between");
  assert.equal(result.tree.props.children[0].props.text, "bold");
  assert.equal(result.tree.props.children[0].props.weight, "semibold");
  assert.deepEqual(
    new Set(result.repairs),
    new Set(["optional-presentation-slot", "text-weight"]),
  );
  for (const [actual, canonical] of [
    ['root = Col(Text("hello"))', 'root = Col([Text("hello")])'],
    [
      'root = Flashcard(Text("apple"), Text("苹果"))',
      'root = Flashcard([Text("apple")], [Text("苹果")])',
    ],
    [
      'root = Popover(Text("详情"), Text("提示"))',
      'root = Popover([Text("详情")], [Text("提示")])',
    ],
  ]) {
    const wrapped = evaluate(actual);
    assert.deepEqual(wrapped?.tree, evaluate(canonical).tree);
    assert.ok(wrapped.repairs.includes("single-child-list"));
  }
  assert.equal(evaluate('root = Chart("bar",Text("missing data"))'), null);
  assert.equal(evaluate('root = Row([Text("x")],"center")'), null);
  assert.equal(evaluate('root = Text("x", weight:"heavy")'), null);
});

test("the same repair preserves the evaluated tree of every advertised component", () => {
  const cases = fixture("native-chat-cases").filter((c) =>
    names.includes(c.name),
  );
  assert.equal(cases.length, names.length);
  for (const sample of cases) {
    const baseline = evaluate(sample.program);
    const lines = sample.program.split("\n");
    assert.match(lines[0], /\)$/);
    lines[0] = lines[0].slice(0, -1) + ",)";
    const repaired = evaluate(lines.join("\n"));
    assert.deepEqual(repaired?.tree, baseline.tree, sample.name);
    assert.equal(repaired.summary, baseline.summary, sample.name);
    assert.ok(repaired.repairs.includes("trailing-comma"), sample.name);
  }
});

test("archived budget source yields text only and never becomes a v2 card", () => {
  const inline =
    'root = Card([TextContent("A, (B)"),StatTiles([{label:"人数",value:"3 人"}])])';
  assert.equal(host.PaperButterflyOpenUI.legacySummary(inline), "A, (B)\n人数 3 人");
  assert.equal(evaluate(inline), null);
  assert.equal(host.PaperButterflyOpenUI.canRecoverProgram(inline), false);
});

test("coach catalogs stay scoped and live-model state declarations are recoverable", () => {
  const { catalogGroup } = host.PaperButterflyOpenUI;
  assert.equal(catalogGroup(["教我国际象棋开局"]), "chess");
  assert.equal(catalogGroup(["换一张看看", "皇室战争速猪卡组"]), "coach");
  assert.equal(catalogGroup(["分析黄金价格", "国际象棋开局"]), "");
  const main = readFileSync(join(assets, "openui-prompt.txt"), "utf8");
  assert.doesNotMatch(main, /^ChessBoard\(|^Arena\(/m);
  const program =
    '$moves = []\n\nroot = Col([ChessBoard($moves,null,"free"),MoveList($moves),Button("开局",@Set($moves,["e4","e5"]))])';
  const first = evaluate(program);
  assert.ok(first.repairs.includes("state-before-root"));
  const changed = evaluate(program, { $moves: ["e4", "e5"] });
  assert.deepEqual(changed.tree.props.children[0].props.moves, ["e4", "e5"]);
  assert.deepEqual(changed.tree.props.children[1].props.moves, ["e4", "e5"]);
  assert.deepEqual(first.tree.props.children[2].props.plan[0].value, [
    "e4",
    "e5",
  ]);
});

test("localized cards from the physical phone resolve to the same eight-card deck", () => {
  const math = (n) =>
    evaluate('root = Col([Text("" + @Elixir(' + JSON.stringify(n) + "))])").tree
      .props.children[0].props.text;
  for (const [name, cost] of [
    ["野猪骑士", 4],
    ["冰人", 2],
    ["火枪手", 4],
    ["加农炮", 3],
    ["火球", 4],
    ["滚木", 2],
    ["骷髅兵", 1],
    ["冰精灵", 1],
  ])
    assert.equal(math(name), String(cost), name);
  const row = evaluate('root = Row([Text("开局")],"center","between")');
  assert.equal(row.tree.props.align, "center");
  assert.equal(row.tree.props.justify, "between");
});

test("prompt variants follow the outgoing turn's actual network and image-search availability", () => {
  for (const group of ["", "-chess", "-coach", "-xiangqi"]) {
    const noSearch = readFileSync(
      join(assets, "openui" + group + "-no-search-prompt.txt"),
      "utf8",
    );
    const offline = readFileSync(
      join(assets, "openui" + group + "-offline-prompt.txt"),
      "utf8",
    );
    assert.doesNotMatch(noSearch, /SearchImage/);
    assert.match(noSearch, /^Map\(/m);
    assert.doesNotMatch(
      offline,
      /^(SearchImage|Image|Map|MapMarker|YouTube)\(/m,
    );
  }
});

test("every worked example in all twelve mobile prompts renders with its advertised catalog", () => {
  for (const domain of ["", "-chess", "-coach", "-xiangqi"]) {
    for (const profile of ["", "-no-search", "-offline"]) {
      const file = "openui" + domain + profile + "-prompt.txt";
      const prompt = readFileSync(join(assets, file), "utf8");
      assert.match(prompt, /Compose the answer like a page/);
      assert.doesNotMatch(prompt, /Your ENTIRE response must be valid openui-lang/);
      const examples = prompt.split("## Examples\n")[1].split("## Important Rules")[0];
      const programs = examples.trim().split(/\n\n(?=Example \d+:)/);
      assert.equal(programs.length, domain === "-coach" ? 2 : 3, file);
      for (const example of programs) {
        const program = example.slice(example.indexOf("root ="));
        assert.ok(evaluate(program)?.tree, file + " / " + example.split("\n")[0]);
      }
    }
  }
});

test("a positional chart height can only move into its unfilled height slot", () => {
  const chart = 'root = Chart("line", [{d:"Mon", p:5}], "d", ["p"], null, ';
  const answer = evaluate(chart + "180)");
  assert.ok(answer.repairs.includes("chart-height-slot"));
  assert.deepEqual(answer.tree, evaluate(chart + "null,180)").tree);
  for (const tail of ["1)", "180,200)", "180.5)", "stacked:180)"])
    assert.equal(evaluate(chart + tail), null);
});

test("body text recovers a heading-only size without changing the text, color or weight", () => {
  const program = 'root = Text("42", "2xl", "success", "semibold")';
  assert.equal(evaluate(program, {}, false), null);
  const result = evaluate(program);
  assert.ok(result.repairs.includes("text-size"));
  assert.deepEqual(result.tree, evaluate(program.replace("2xl", "lg")).tree);
  assert.equal(evaluate(program.replace("2xl", "huge")), null);
});

test("the native evaluator accepts the documented built-ins and logical expressions", () => {
  const expressions = [
    ["@Abs(-3)", "3"], ["@Round(1.26,1)", "1.3"], ["@Count([1,2])", "2"],
    ["@Sum([1,3])", "4"], ["@Avg([1,3])", "2"], ["@Min([3,1])", "1"],
    ["@Max([3,1])", "3"], ["@Floor(1.9)", "1"], ["@Ceil(1.1)", "2"],
    ['@First(@Sort([{n:2},{n:1}], "n")).n', "1"],
    ['true && (false || true) ? "yes" : "no"', "yes"],
  ];
  for (const [expression, result] of expressions) {
    const value = evaluate('root = Col([Text("" + (' + expression + '))])');
    assert.equal(value?.tree.props.children[0].props.text, result, expression);
  }
  assert.ok(evaluate("root = Col([Text(done)])\npos = {done: \"ok\"}\ndone = pos.done"));
  assert.equal(evaluate("root = Col([a])\na = Col([a])"), null);
});

test("中国象棋练习、棋谱与跟进发往中国象棋目录", () => {
  const group = host.PaperButterflyOpenUI.catalogGroup;
  for (const question of [
    "教我走当头炮",
    "中国象棋棋谱",
    "下象棋",
    "Chinese chess",
    "炮二平五",
    "马８进７",
  ]) {
    assert.equal(group([question]), "xiangqi", question);
  }
  assert.equal(group(["给我看棋谱", "教我走当头炮"]), "xiangqi");
  assert.equal(group(["再来一盘", "下象棋"]), "xiangqi");
  assert.equal(group(["国际象棋残局", "中国象棋"]), "chess");
  assert.equal(group(["周末天气", "中国象棋"]), "");
  for (const domain of ["-xiangqi", "-chess", "-coach", ""]) {
    const text = readFileSync(
      join(assets, "openui" + domain + "-offline-prompt.txt"),
      "utf8",
    );
    assert.equal(/^XiangqiBoard\(/m.test(text), domain === "-xiangqi");
    assert.equal(/^ChessBoard\(/m.test(text), domain === "-chess");
  }
  const program =
    'root = Col([XiangqiBoard($moves),Text(@Last($moves))])\n$moves = ["炮二平五"]';
  const played = evaluate(program, { $moves: ["h2e2", "h9g7"] });
  assert.equal(played.tree.props.children[0].props.binding, "$moves");
  assert.equal(played.tree.props.children[0].props.surfaceGroup, "xiangqi");
  assert.equal(played.tree.props.children[1].props.text, "h9g7");
  assert.match(played.summary, /中国象棋/);
});

test("中国象棋规则、中文棋谱、复盘及无着可走的终局", async () => {
  const { readScore, positionAt, startFen } = await import(
    "./surfaces/xiangqi-game.mjs"
  );
  const initial = positionAt(readScore(null, []), 0);
  assert.equal(initial.moves.length, 44);
  assert.ok(!initial.moves.includes("b0d1")); // c0 blocks this horse.
  assert.ok(!initial.moves.includes("h2h7")); // Two cannons with no screen.
  assert.ok(initial.moves.includes("h2h9")); // h7 is the single screen to the horse.
  assert.ok(!initial.moves.includes("e3d3")); // Soldier has yet to cross the river.
  assert.ok(!initial.moves.includes("e0e2")); // General cannot leap.
  const puzzle = (fen) => {
    const score = readScore(fen, []);
    assert.ok(score.initial, score.error);
    return positionAt(score, 0);
  };
  const eye = puzzle("4k4/9/9/9/4p4/9/9/9/3P5/2B1K4 w - - 0 1");
  assert.ok(!eye.moves.includes("c0e2"));
  assert.ok(eye.moves.includes("c0a2"));
  const pinned = puzzle("4k4/9/9/9/4C4/9/9/9/9/4K4 w - - 0 1");
  assert.ok(!pinned.moves.includes("e5f5"));
  const score = readScore(startFen.replace(" w ", " r "), [
    "炮二平五",
    "马８进７",
  ]);
  assert.equal(score.error, undefined);
  assert.equal(score.steps[0].label, "炮二平五");
  assert.equal(score.steps[1].label.normalize("NFKC"), "马8进7");
  assert.equal(positionAt(score, 1).game.get("e2").type, "c");
  assert.equal(positionAt(score, 0).game.get("h2").type, "c");
  assert.equal(
    readScore(null, ["h2e2", "h9g7"]).steps[1].fen,
    score.steps[1].fen,
  );
  assert.match(readScore("bad", []).error, /起始局面无效/);
  const invalid = readScore(null, ["炮二平五", "h2e2"]);
  assert.equal(invalid.steps.length, 1);
  assert.match(invalid.error, /第 2 着/);
  assert.equal(
    puzzle("4k4/3R1R3/9/9/9/9/9/9/9/3K5 b - - 0 1").status,
    "黑方困毙，红方胜",
  );
  assert.equal(
    puzzle("4k4/3R1R3/4R4/9/9/9/9/9/9/3K5 b - - 0 1").status,
    "黑方被将死，红方胜",
  );
});

test("困毙要求行棋方全军无着，黑红双方同样判负，悔棋恢复", async () => {
  const { readScore, positionAt } = await import("./surfaces/xiangqi-game.mjs");
  const fen = "4k4/R4R3/9/9/9/9/9/9/9/5K3 w - - 0 1";
  const score = readScore(fen, ["车九平六"]);
  const end = positionAt(score, 1);
  assert.equal(end.stalemate, true);
  assert.equal(end.game.isCheck(), false);
  assert.equal(end.moves.length, 0);
  assert.equal(end.status, "黑方困毙，红方胜");
  assert.ok(positionAt(score, 0).moves.includes("a8d8"));
  const pawn = positionAt(
    readScore("4k4/3R1R3/9/p8/9/9/9/9/9/5K3 b - - 0 1", []),
    0,
  );
  assert.deepEqual(pawn.moves, ["a6a5"]);
  assert.equal(pawn.stalemate, false);
  const red = positionAt(
    readScore("5k3/9/9/9/9/9/9/9/3r1r3/4K4 w - - 0 1", []),
    0,
  );
  assert.equal(red.status, "红方困毙，黑方胜");
  assert.match(readScore(null, ["--"]).error, /不合法/);
  assert.match(
    readScore("4k4/9/9/9/9/9/9/9/9/2K6 w - - 0 1", []).error,
    /九宫/,
  );
  assert.equal(
    host.PaperButterflyOpenUI.catalogGroup(["教我走一个困毙的残局"]),
    "xiangqi",
  );
});

test("the phone's missing-general example and verified double-rook lesson stay distinct", async () => {
  const { lessons, readScore, positionAt } = await import("./surfaces/xiangqi-game.mjs");
  const original = "3aka3/R4R3/9/9/9/9/9/9/9/9 w - - 0 1";
  assert.equal(readScore(original, []).initial, undefined);
  assert.match(readScore(original, []).error, /缺少红帅/);
  const withGeneral = original.replace(/9 w/, "5K3 w");
  assert.deepEqual(positionAt(readScore(withGeneral, ["a8e8"]), 1).moves.sort(), ["d9e8", "f9e8"]);
  const lesson = lessons.find((entry) => entry.name === "双车错");
  const score = readScore(lesson.name, lesson.line);
  assert.equal(score.error, undefined);
  assert.deepEqual(score.steps.map((s) => s.label), ["车九进二", "将５退１", "车八进二", "将５退１", "车九进二"]);
  assert.deepEqual(positionAt(score, 1).moves, ["e7e8"]);
  assert.deepEqual(positionAt(score, 3).moves, ["e8e9"]);
  assert.equal(positionAt(score, 5).status, "黑方被将死，红方胜");
  for (const question of ["教我怎么走象棋里面的双车错", "教我双车错", "雙車錯"])
    assert.equal(host.PaperButterflyOpenUI.catalogGroup([question, "铃屋什造是谁"]), "xiangqi");
  const prompt = readFileSync(join(assets, "openui-xiangqi-offline-prompt.txt"), "utf8");
  assert.ok(prompt.includes('XiangqiBoard($moves,"双车错")'));
  assert.ok(prompt.includes("a7a9"));
});

test("card entrance follows reading order and reveals each complete table row", () => {
  const rows = '[["一"],[Badge("二")],[2],[3],[4],[5],[6],[7],[8],[9]]';
  const result = evaluate(`root = Col([Col([Title("标题"), Text("摘要")]), Spacer(), Row([Badge("指标一"), Badge("指标二")]), Card([Table(["数值"], ${rows})]), Divider(), Celebration(false), Title("后续章节"), Text("末尾介绍")])`);
  const card = result.tree;
  const [head, spacer, indicators, panel, divider, celebration, nextSection, finalText] = card.props.children;
  assert.deepEqual(head.props.children.map((node) => node.entranceStep), [0, 1]);
  assert.equal(spacer.entranceStep, undefined);
  assert.deepEqual(indicators.props.children.map((node) => node.entranceStep), [2, 3]);
  assert.equal(panel.entranceDecoration, 4);
  assert.equal(panel.props.children[0].entranceHeader, 4);
  assert.deepEqual(panel.props.children[0].entranceRows, [5, 6, 7, 8, 9, 10, 11, 12, 13, 14]);
  assert.equal(divider.entranceStep, 14);
  assert.deepEqual([celebration.entranceStep, nextSection.entranceStep, finalText.entranceStep], [15, 16, 17]);
  assert.equal(result.entrance.times.length, 18);
  assert.equal(result.entrance.surfaces, 1);
  const table = evaluate(`root = Table(["数值"], ${rows})`).tree;
  assert.equal(table.entranceHeader, 0);
  assert.deepEqual(table.entranceRows, [1, 2, 3, 4, 5, 6, 7, 8, 9, 10]);
});

test("whole titles, prose batches and table rows follow the same presentation order", () => {
  const program = 'root = Col([Card([Title("封面")]),Title("升学表现"),Text("先显示一组词语，稍后继续这一句。"),Table(["栏目","结果"],[["第一行",123],["第二行","已完成"]]),Badge("继续")])';
  const result = evaluate(program);
  const [card, heading, prose, table, badge] = result.tree.props.children;
  assert.equal(card.props.children[0].entranceTextBatches, undefined);
  assert.equal(heading.entranceTextBatches, undefined);
  assert.equal(prose.entranceTextBatches, 2);
  assert.equal(table.entranceTextOffsets, undefined);
  assert.deepEqual([table.entranceHeader, ...table.entranceRows], [3, 4, 5]);
  assert.deepEqual(result.entrance, { times: [0, 115, 230, 445, 560, 650, 740], duration: 1130, surfaces: 0 });
  assert.equal(badge.entranceStep, 6);
});

test("list titles, details and ranking rows have distinct stages", () => {
  const result = evaluate('root = Col([List([ListItem("先读标题","再读说明"), "次项"]), Chart("bar", [{n:"拿铁", a:12, b:10}, {n:"美式", a:8, b:6}], "n", ["a","b"], presentation: "ranking")])');
  const [list, chart] = result.tree.props.children;
  assert.deepEqual(list.entranceRows, [0, 2]);
  assert.equal(list.props.items[0].entranceDetail, 1);
  assert.equal(chart.entranceStep, 3);
  assert.deepEqual(chart.entranceRows, [4, 5]);
  assert.equal(chart.entranceChart, undefined);
});

test("charts draw before revealing each visible value row in order", () => {
  const program = 'root = Col([Chart("bar", [{name:"拿铁",value:120},{name:"美式",value:86},{name:"冷萃",value:72},{name:"手冲",value:40}], "name", ["value"]), Badge("下一项")])';
  const result = evaluate(program);
  const [chart, badge] = result.tree.props.children;
  assert.deepEqual(chart.entranceChart, { plotDuration: 320, rowDuration: 180 });
  assert.equal(chart.entranceStep, 0);
  assert.deepEqual(chart.entranceRows, [1, 2, 3, 4]);
  assert.deepEqual(result.entrance.times, [0, 320, 405, 490, 575, 755]);
  assert.equal(badge.entranceStep, 5);

  const monthly = Array.from({ length: 7 }, (_, i) => `{month:"${i + 1}月",value:${i + 1}}`).join(",");
  const line = (rows) => evaluate(`root = Chart("line", [${rows}], "month", ["value"])`);
  const six = line(monthly.slice(0, monthly.lastIndexOf(",{")));
  assert.deepEqual(six.tree.entranceRows, [1, 2, 3, 4, 5, 6]);
  assert.equal(six.entrance.duration, 925);
  const seven = line(monthly);
  assert.equal(seven.tree.entranceRows, undefined);
  assert.deepEqual(seven.entrance.times, [0]);
});

test("presentation can wait for embedded surfaces and the final planned step", () => {
  const program = 'root = Col([Title("棋局"),XiangqiBoard($moves),Text("下一步")])\n$moves = []';
  const result = evaluate(program);
  assert.deepEqual(result.entrance, { times: [0, 115, 230], duration: 505, surfaces: 1 });
  assert.equal(result.tree.props.children[1].entranceSurface, 0);
  assert.deepEqual(evaluate('root = Text("普通文字")').entrance, { times: [0], duration: 140, surfaces: 0 });
});

test("search reads card options and HTML text without indexing the rendering source", () => {
  const markup = '<style>.onlyInCSS { color: red; }</style><p>Harbor &amp; Pier</p><p hidden>HiddenPageText</p><div style="display:none">InlineHidden</div><script>const scriptOnly = true;</script>';
  const program = 'root = Col([Select($port, [{value:"privateKey", label:"LyonOption"}, {value:"paris", label:"Paris"}], "Port"), HtmlView(' +
    JSON.stringify(markup) + ', 100, "Ports")])\n$port = "paris"';
  const output = JSON.parse(host.PaperButterflyOpenUI.run(JSON.stringify({ program, searchText: true })));
  assert.ok(output.searchText.includes("LyonOption"));
  assert.deepEqual(output.htmlPages[0].fallback, []);
  const staticProgram = 'root = Col([HtmlView("<p>Harbor &amp; Pier</p><p hidden>HiddenPageText</p>")])';
  const staticCard = JSON.parse(host.PaperButterflyOpenUI.run(JSON.stringify({ program: staticProgram, searchText: true })));
  assert.deepEqual(staticCard.htmlPages[0].fallback, ["Harbor & Pier"]);
  assert.ok(!output.summary.includes("LyonOption"));
  for (const excluded of ["privateKey", "onlyInCSS", "HiddenPageText", "InlineHidden", "scriptOnly", "<p>"]) {
    assert.ok(![...output.searchText, ...output.htmlPages[0].fallback].some((fragment) => fragment.includes(excluded)), excluded);
  }
});
