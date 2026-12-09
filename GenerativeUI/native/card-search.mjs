import { parseFragment } from "parse5";

const blockTags = new Set([
  "address", "article", "aside", "blockquote", "br", "div", "footer", "form",
  "h1", "h2", "h3", "h4", "h5", "h6", "header", "li", "main", "p", "section",
  "td", "th", "tr",
]);
const hiddenTags = new Set([
  "head", "iframe", "noscript", "script", "style", "template", "title",
]);

function htmlText(markup) {
  const root = parseFragment(markup);
  // If code or stylesheet rules can change visibility, use the rendered snapshot.
  // A plain-text fallback in that case could include text the card hides.
  function requiresRender(node) {
    return ["script", "style", "link"].includes(node.tagName) ||
      node.attrs?.some(({ name }) => name.startsWith("on")) ||
      (node.childNodes ?? []).some(requiresRender);
  }
  if (requiresRender(root)) return [];
  const pieces = [];
  function visit(node) {
    if (hiddenTags.has(node.tagName) || node.attrs?.some(({ name, value }) =>
      name === "hidden" ||
      (name === "type" && value.toLowerCase() === "hidden") ||
      (name === "style" && /(?:display\s*:\s*none|visibility\s*:\s*hidden)\b/i.test(value)))) return;
    if (node.nodeName === "#text") pieces.push(node.value);
    if (blockTags.has(node.tagName)) pieces.push("\n");
    for (const child of node.childNodes ?? []) visit(child);
    if (blockTags.has(node.tagName)) pieces.push("\n");
  }
  visit(root);
  return pieces.join("").split(/\n+/).map((line) => line.replace(/\s+/g, " ").trim()).filter(Boolean);
}

// Use display fields from the evaluated tree. Props used to drive a card (e.g. URLs,
// action arguments, HTML source, and stable option values) are never copied verbatim.
export function cardSearchText(tree) {
  const text = new Set();
  const htmlPages = new Set();
  function add(value) {
    if (typeof value === "string" && value.trim()) text.add(value.trim());
    else if (typeof value === "number") text.add(String(value));
    else if (Array.isArray(value)) value.forEach(add);
    else if (value?.name && value.props) visit(value);
  }
  function visit({ name, props: p }) {
    add([p.children, p.text, p.title, p.label, p.subtitle, p.caption, p.description]);
    switch (name) {
      case "Text":
      case "Markdown":
        add(p.content);
        break;
      case "Code":
        add(p.code);
        break;
      case "List":
      case "Carousel":
        add(p.items);
        break;
      case "Popover":
      case "Flashcard":
        add([p.trigger, p.content, p.front, p.back]);
        break;
      case "Select":
      case "RadioGroup":
      case "SegmentedControl":
        add(p.placeholder);
        for (const option of p.options ?? []) {
          add(typeof option === "string" ? option : [option.label, option.description]);
        }
        break;
      case "Input":
      case "TextArea":
      case "DatePicker":
        add([p.value, p.placeholder]);
        break;
      case "Slider":
        add([p.value, p.unit, p.marks?.map((mark) => mark.label)]);
        break;
      case "Table":
        add([p.columns, p.rows]);
        break;
      case "Chart":
        add(p.series);
        for (const row of p.data ?? []) add([row[p.x], ...p.series.map((key) => row[key])]);
        break;
      case "HtmlView":
        if (typeof p.html === "string") htmlPages.add(p.html);
        break;
      case "Timeline":
        for (const item of p.items ?? []) add([item.title, item.label, item.description, item.date]);
        break;
      case "Map":
        add(p.markers);
        break;
      case "MapMarker":
        add(p.category);
        break;
      case "Image":
        add(p.alt);
        break;
      default:
        break;
    }
  }
  visit(tree);
  return { searchText: [...text], htmlPages: [...htmlPages].map((markup) => ({ markup, fallback: htmlText(markup) })) };
}
