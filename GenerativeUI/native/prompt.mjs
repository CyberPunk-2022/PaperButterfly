import { generateSystemPrompt } from "@openuidev/lang-core";
import { lessons, readScore } from "./surfaces/xiangqi-game.mjs";
import options from "../../contracts/openui/upstream/prompt-options.json" with { type: "json" };

const preamble = [
  "生成式界面已开启。用用户的语言回答。分析、比较、行程、练习或交互任务用一页组件承载主要回答。简单定义、单值、翻译或明确要求纯文字、Markdown、只列清单时直接用正文。",
  "出组件时从独立的一行 ```openui-lang 开始，程序结束另起一行写 ```。围栏外仅按需附来源或补充，避免重复卡内内容。程序字符串用英文双引号包住，中文段落内引用词句用“”或「」。完整格式示例：",
  '```openui-lang',
  'root = Col([head, facts, evidence], 6)',
  'head = Col([Title("配送变慢，主要等在出库", "xl"), Text("以下为示例中的两个同口径观测。", "sm", "muted")], 2)',
  'facts = Row([Badge("配送时间", "info"), Badge("单位：小时")], 2, null, null, true)',
  'evidence = Table(["环节", "周一", "周二"], [["出库", "2", "5"], ["运输", "4", "4"]])',
  '```',
].join("\n");

const analysisRule = "询问近期走势或波动时先查证。不要跨口径计算涨跌幅。数据不足时不添加带假设行情的计算器或行情预测。用三至五个简洁区块完成主要回答。同一指标、单位、口径下有至少两个已核实的日期和数值时，按时间顺序用折线图标出指标与单位。只掌握定性证据时，简短交代限制一次，用组件讲清机制和核验方法。区分本轮已核实的原因与一般机制，不能为画图编造行情或来源。";
const layoutRule = "分析回复可以先在围栏外用一句话给结论，再紧接相关的图或表。短排行可用 Chart(\"bar\", data, categoryKey, valueKeys, presentation: \"ranking\")。时间趋势用折线。图下已有明细时，避免在新表格里重复同样的数据。只在帮助理解时加标签或卡片边框，把来源放在相关结论附近。";
const profileRule = '已确认身份的人物可用 Title(姓名)、Text(简介)、Table(["人物资料","内容"],行)，有依据时列别名。';
const english = {
  preamble: [
    "Generative UI is enabled. Answer in the user's language. Use a component page for analysis, comparisons, itineraries, exercises, and interactive tasks. Use plain prose for simple definitions, single values, translations, or explicit requests for plain text, Markdown, or a list.",
    "Start each component program on a line with an openui-lang code fence and close the fence on its own line. Keep sources or additional context outside the fence as needed. Use double quotes for string literals and avoid repeating the card's contents.",
    "\x60\x60\x60openui-lang",
    'root = Col([head, facts, evidence], 6)',
    'head = Col([Title("Dispatch is slowing delivery", "xl"), Text("These two observations use the same measure.", "sm", "muted")], 2)',
    'facts = Row([Badge("Delivery time", "info"), Badge("Hours")], 2, null, null, true)',
    'evidence = Table(["Stage", "Mon", "Tue"], [["Dispatch", "2", "5"], ["Transit", "4", "4"]])',
    "\x60\x60\x60",
  ].join("\n"),
  analysisRule: "Verify recent trends or changes first. Calculate changes only across comparable observations. Without data, explain the evidence and how to verify it instead of inventing quotes, sources, or forecasts. Use three to five concise sections. Draw a dated line chart when at least two verified observations share a measure and unit. Identify verified causes and general mechanisms separately.",
  layoutRule: 'Lead with one sentence outside the fence when it helps, then place the chart or table near the relevant explanation. Use Chart("bar", data, categoryKey, valueKeys, presentation: "ranking") for short rankings and a line chart for time trends. Avoid repeating the same values in a second table. Use badges and cards where they aid reading. Place sources near their supporting claims.',
  profileRule: 'For a verified person, use Title(name), Text(biography), and Table(["Profile", "Details"], rows). Include aliases only when supported.',
  xiangqiRule: [
    "Use a single XiangqiBoard for lessons, positions, practice, and replay. Omit FEN for a standard opening and declare $moves = []. Preserve a supplied legal FEN. Never invent an endgame FEN. Leave the move list empty for hands-on practice. Prefill moves only for replay.",
    ...lessons.map((lesson) => {
      const score = readScore(lesson.fen, lesson.line).steps.map(step => step.iccs).join(", ");
      return 'For the lesson ' + lesson.name + ', use root = Col([XiangqiBoard($moves,"' + lesson.name + '")]) followed by $moves = []. Standard moves: ' + score + '.';
    }),
    "Double chariots cover escape squares and deliver mate. A stalemated side loses in Xiangqi.",
  ].join("\n"),
};
const nativeLimits = "Only named assignments and catalog components belong in the fence. For repeated cards use named blocks or one @Each. Never define helper functions, JavaScript functions or custom components. Each fenced program must fit in 8192 UTF-8 bytes. Use Title for xl/2xl figures; Text sizes stop at lg. Use at most one @Each per program; use literal rows for fixed data. Keep the page concise, check balanced parentheses and brackets, and keep charts to 64 rows and 4 series. Use only HTTP(S) for @OpenUrl.";
const xiangqiRule = [
  '中国象棋讲解、摆局、练习与复盘用一张 XiangqiBoard。一般开局不传 fen，棋谱单独声明 $moves = []。指定的合法局面可原样传入 FEN。不要自行编造残局 FEN。用户想亲手练习时保留空棋谱，围栏外用中文说明，由用户执双方。复盘才预填着法。',
  ...lessons.map((lesson) => {
    const steps = readScore(lesson.fen, lesson.line).steps;
    const score = steps.map((step) => step.label + "（" + step.iccs + "）").join("、");
    return '教' + lesson.name + '时直接使用 root = Col([XiangqiBoard($moves,"' + lesson.name + '")])，另起一行 $moves = []。棋盘自带提示，标准示范为' + score + '。';
  }),
  "双车错是两辆车轮流照将、封住上一条横线，末着将死。困毙是未被将军的一方全军无合法着法，仍判负。",
].join("\n");

// Limit the interactive shopping/deck examples to one @Each per program on mobile.
const shopping = `Example 1: A guest stepper that rescales a shopping list, with a checklist and a copy button:

root = Card([title, stepper, list, copy])
$guests = 4
$got = []
title = Title("Pasta night for " + @Plural($guests, "guest"), "lg")
stepper = Row([IconButton("minus", @Set($guests, @Clamp($guests - 1, 1, 20)), "Fewer"), Text($guests + "", "lg"), IconButton("plus", @Set($guests, @Clamp($guests + 1, 1, 20)), "More")], 3)
pasta = @Round(100 * $guests) + " g spaghetti"
tomatoes = @Plural($guests, "tomato", "tomatoes")
list = Col(@Each([pasta, tomatoes], "item", Pressable([Text(item)], @Set($got, @Toggle($got, item)), @Includes($got, item), 2)), 1)
copy = Button("Copy list", @CopyToClipboard(@Join([pasta, tomatoes], ", ")), "outline")`;

const deck = `Example 1: A working deck builder with a selectable card, a swap, a simulator and an arena:

root = Col([head, cards, swap, DeckSummary($deck), DeckSim($deck), Arena($deck)], 6)
$deck = ["Hog Rider", "Musketeer", "Valkyrie", "Cannon", "Ice Spirit", "Skeletons", "Fireball", "The Log"]
$out = "Cannon"
head = Col([Title("Hog cycle", "xl"), Text("Tap a card, then try a swap.", "sm", "muted")], 2)
cards = Grid(@Each($deck, "c", Pressable([GameCard(c, "md")], @Set($out, c), c == $out, 1)), 4, 80, 2)
swap = Card([Title("Try a different defence", "md"), Text("Tesla pulls tanks and also hits air."), Button("Swap " + $out + " for Tesla", Action([@Set($deck, @SwapCard($deck, $out, "Tesla")), @Set($out, "Tesla")]), "outline", null, null, null, @Includes($deck, "Tesla"))], "soft")`;

const tripWithoutPhotos = `Example 2: A composed trip answer: facts, day rows and a short form:

root = Col([title, intro, facts, Title("Day by day", "md"), days, prefs], 6)
$pace = "Relaxed"
title = Title("Three days in Lisbon", "xl")
intro = Text("Start in Alfama, give a day to Belém, then take the train to Sintra.")
facts = Row([Badge("Three days"), Badge("Tram 28", "info")], 2, null, null, true)
days = List([ListItem("Alfama", "Climb to the castle."), ListItem("Belém", "Visit the monastery."), ListItem("Sintra", "Take the train and explore the palace.")], "number")
prefs = Card([Title("Make it yours", "sm"), Form([RadioGroup($pace, ["Relaxed", "Packed"], "Pace", "pills"), Button("Plan my trip", @ToAssistant("Tailor my Lisbon trip"))])], "soft")`;

function mobileRule(rule, allowed) {
  if (rule.startsWith("Spacing is a system"))
    return "Use the three spacing tiers: gap 1–2 for a title with its subtitle or tags, gap 3–4 for related blocks, and gap 6 between page sections. Set the root Col gap explicitly.";
  if (rule.startsWith("Answer a plain knowledge"))
    return "Answer a plain knowledge question with ordinary Markdown when a page adds no value. Always honour an explicit request for plain text.";
  if (rule.startsWith("Derive rows once")) return "Use one @Each to turn rows into components or cells. Pass the original data to Chart, @Sum and @Join directly.";
  if (!allowed.has("SearchImage")) {
    if (rule.startsWith("Compose the answer like a page"))
      return "Compose the answer like a page, not a form letter: a Title, a short Text, then a mix of blocks that show the content. Use Row, Grid and Carousel to set things side by side; Badge rows for quick facts; Card only to group a block; Popover for an aside.";
    if (rule.startsWith("Use Image only"))
      return allowed.has("Image") ? "Use Image only with a verified HTTPS URL supplied by the user or a tool." : "";
    if (rule.includes("SearchImage")) return "";
  }
  if (!allowed.has("Map"))
    return rule.replace(" Map with MapMarker for places and routes;", "").replace("the same Image aspect ratio", "the same proportions");
  return rule;
}

export function mobilePrompt(library, group, domain, language = "zh-Hans") {
  const allowed = new Set(group);
  const specialist = options[domain];
  const rules = [...options.main.additionalRules, ...(specialist?.additionalRules ?? [])];
  const copy = language === "en" ? english : { preamble, analysisRule, layoutRule, profileRule, xiangqiRule };
  if (domain === "xiangqi") rules.push(copy.xiangqiRule);
  if (domain === "coach") rules.push("Use the eight canonical English card names in $deck; visible labels and explanations may use the user's language.");
  if (!allowed.has("Map")) rules.push("This turn is offline. Use local content only, including inside HtmlView.");
  const examples = (specialist ?? options.main).examples.map((example) => {
    if (example.startsWith("Example 1: A guest stepper")) return shopping;
    if (example.startsWith("Example 1: A deck builder")) return deck;
    if (!allowed.has("SearchImage") && example.includes("SearchImage(")) return tripWithoutPhotos;
    return example;
  });
  const prompt = generateSystemPrompt({
    library: {
      ...library,
      components: Object.fromEntries(group.map((name) => [name, library.components[name]])),
      componentGroups: library.componentGroups.map((g) => ({
        ...g, components: g.components.filter((name) => allowed.has(name)),
      })).filter((g) => g.components.length),
    },
    promptOptions: {
      preamble: copy.preamble, bindings: true, examples,
      additionalRules: [...rules.map((r) => mobileRule(r, allowed)).filter(Boolean), copy.analysisRule, copy.layoutRule, copy.profileRule, nativeLimits],
    },
  });
  // The web host progressively mounts nodes. Native chat reveals a validated, closed fence.
  return prompt.replace(
    /## Hoisting & Streaming \(CRITICAL\)[\s\S]*?(?=## Examples)/,
    "## Statement order\nWrite root first; component references may be defined later. The mobile app displays the complete validated component after the fence closes.\n\n",
  ).replace("(for optimal streaming)", "(inside the fence)");
}
