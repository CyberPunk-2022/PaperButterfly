import { createLibrary, createParser, createStore, createStreamingParser, defineComponent, evaluateRoot } from "@openuidev/lang-core";
import { functions } from "./node_modules/@openuidev/intelligent-ui-library/dist/lib/functions/index.mjs";
import { CardSchema } from "./node_modules/@openuidev/intelligent-ui-library/dist/lib/Card/schema.mjs";
import { RowSchema } from "./node_modules/@openuidev/intelligent-ui-library/dist/lib/Row/schema.mjs";
import { ColSchema } from "./node_modules/@openuidev/intelligent-ui-library/dist/lib/Col/schema.mjs";
import { TitleSchema } from "./node_modules/@openuidev/intelligent-ui-library/dist/lib/Title/schema.mjs";
import { TextSchema } from "./node_modules/@openuidev/intelligent-ui-library/dist/lib/Text/schema.mjs";
import { SpacerSchema } from "./node_modules/@openuidev/intelligent-ui-library/dist/lib/Spacer/schema.mjs";
import { ButtonSchema } from "./node_modules/@openuidev/intelligent-ui-library/dist/lib/Button/schema.mjs";
import { GridSchema } from "./node_modules/@openuidev/intelligent-ui-library/dist/lib/Grid/schema.mjs";
import { CaptionSchema } from "./node_modules/@openuidev/intelligent-ui-library/dist/lib/Caption/schema.mjs";
import { ChartSchema } from "./node_modules/@openuidev/intelligent-ui-library/dist/lib/Chart/schema.mjs";
import { IconSchema } from "./node_modules/@openuidev/intelligent-ui-library/dist/lib/Icon/schema.mjs";
import { SliderSchema } from "./node_modules/@openuidev/intelligent-ui-library/dist/lib/Slider/schema.mjs";

const components = {
  Card: CardSchema, Row: RowSchema, Col: ColSchema, Title: TitleSchema,
  Text: TextSchema, Spacer: SpacerSchema, Button: ButtonSchema, Grid: GridSchema,
  Caption: CaptionSchema, Chart: ChartSchema, Icon: IconSchema, Slider: SliderSchema,
};
const library = createLibrary({
  root: "Card",
  components: Object.entries(components).map(([name, props]) => defineComponent({ name, props, description: "" })),
  functions,
});
const schema = library.toJSONSchema();

function createEvaluation(result) {
  const store = createStore();
  store.initialize(result.stateDeclarations, {});
  const callableFunctions = Object.fromEntries(Object.entries(schema.functions).map(
    ([name, definition]) => [name, { ...definition, fn: library.functions[name].fn }],
  ));
  return {
    store,
    ctx: {
      getState: (name) => store.get(name),
      resolveRef: () => undefined,
      functions: callableFunctions,
    },
    library,
    errors: [],
  };
}

function walk(node, nodes = []) {
  if (Array.isArray(node)) {
    for (const child of node) walk(child, nodes);
  } else if (node && typeof node === "object") {
    if (node.type === "element") nodes.push(node);
    for (const value of Object.values(node)) walk(value, nodes);
  }
  return nodes;
}

function chartSummary(nodes) {
  const chart = nodes.find((node) => node.typeName === "Chart").props;
  const last = chart.data.at(-1);
  return {
    points: chart.data.length,
    lastYear: last.year,
    balance: Number(last.Balance.toFixed(2)),
    contributions: last.Contributions,
    indicators: nodes.filter((node) => node.typeName === "Title" && node.props.size === "xl")
      .map((node) => node.props.text),
  };
}

export function run(source) {
  const parsed = createParser(schema, "Card").parse(source);
  const evaluation = createEvaluation(parsed);
  const firstNodes = walk(evaluateRoot(parsed, evaluation));
  const first = chartSummary(firstNodes);
  evaluation.store.set("$years", 10);
  const updated = chartSummary(walk(evaluateRoot(parsed, evaluation)));

  const streaming = createStreamingParser(schema, "Card");
  const partial = streaming.set(source.split("\n").slice(0, 7).join("\n") + "\n", false);
  const complete = streaming.set(source, true);
  const streamedEvaluation = createEvaluation(complete);
  const streamedNodes = walk(evaluateRoot(complete, streamedEvaluation));

  return JSON.stringify({
    root: firstNodes[0].typeName,
    elementCount: firstNodes.length,
    functionCount: functions.length,
    sliderTargets: firstNodes.filter((node) => node.typeName === "Slider")
      .map((node) => node.props.value.target),
    resetTargets: firstNodes.find((node) => node.typeName === "Button").props.action.steps[0].targets,
    first,
    updated,
    partialRoot: partial.root?.typeName,
    streamingMatches: JSON.stringify(streamedNodes) === JSON.stringify(firstNodes),
    parseErrors: [...parsed.meta.errors, ...complete.meta.errors],
    unresolved: [...parsed.meta.unresolved, ...complete.meta.unresolved],
    runtimeErrors: [...evaluation.errors, ...streamedEvaluation.errors],
    hasFetch: typeof fetch !== "undefined",
  });
}
