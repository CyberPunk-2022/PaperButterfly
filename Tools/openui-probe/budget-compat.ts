import { createParser, type ElementNode } from "@openuidev/lang-core";
import { budgetLibrary } from "./legacy/budgetCatalog";
import { validateBudget } from "./legacy/budgetContract";

const parser = createParser(budgetLibrary.toJSONSchema(), "Card");

function componentTree(node: ElementNode): object {
  const { children, ...props } = node.props;
  if (Array.isArray(children)) {
    props.children = children.map(componentTree);
  }
  return { name: node.typeName, props };
}

export function run(source: string): string {
  const validation = validateBudget(source, false);
  if (validation.status !== "valid") return JSON.stringify(validation);
  const parsed = parser.parse(source);
  if (!parsed.root) throw new Error("Valid budget has no root");
  return JSON.stringify({ ...validation, tree: componentTree(parsed.root) });
}
