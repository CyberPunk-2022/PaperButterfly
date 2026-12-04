import { createLibrary, defineComponent } from "@openuidev/lang-core";
import { z } from "zod";

const label = z.string().min(1).max(160);

const TextContent = defineComponent({
  name: "TextContent",
  props: z.object({ text: label, style: z.enum(["small", "large-heavy"]).optional() }),
  component: null,
  description: "标题、假设或简短说明",
});

const StatTiles = defineComponent({
  name: "StatTiles",
  props: z.object({
    items: z.array(z.object({ label, value: label, icon: z.enum(["wallet", "user"]).optional() })).min(1).max(6),
  }),
  component: null,
  description: "一组关键指标，比如总额、人均或完成量",
});

const PieChart = defineComponent({
  name: "PieChart",
  props: z.object({
    labels: z.array(label).min(1).max(8),
    values: z.array(z.number().nonnegative().max(10_000_000)).min(1).max(8),
    variant: z.enum(["pie", "donut"]).optional(),
    appearance: z.enum(["circular", "semiCircular"]).optional(),
  }),
  component: null,
  description: "各分项占总量的图表。标签与值一一对应，标签包含数值或单位",
});

const Card = defineComponent({
  name: "Card",
  props: z.object({
    children: z.array(z.union([TextContent.ref, StatTiles.ref, PieChart.ref])).min(1).max(8),
  }),
  component: null,
  description: "根卡片，容纳最多八个组件",
});

export const budgetComponents = { Card, TextContent, StatTiles, PieChart };
export const budgetLibrary = createLibrary({ root: "Card", components: Object.values(budgetComponents) });

export const budgetProgram = [
  "root = Card([title, trip, amounts, expenses])",
  'title = TextContent("周末旅行预算", "large-heavy")',
  'trip = TextContent("3 人 · 当日往返", "small")',
  'amounts = StatTiles([{label: "总预算", value: "¥300", icon: "wallet"}, {label: "每人", value: "¥100", icon: "user"}])',
  'expenses = PieChart(["门票 ¥120", "餐饮 ¥180"], [120, 180], "donut", "semiCircular")',
].join("\n");
