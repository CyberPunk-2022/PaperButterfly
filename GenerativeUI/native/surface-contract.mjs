// Bounds apply before a native view, resource loader, or browser receives model data.
export function stateValue(value) {
  let remaining = 1024;
  function visit(v, depth) {
    if (--remaining < 0 || depth > 10) return false;
    if (v === null || typeof v === "boolean") return true;
    if (typeof v === "number") return Number.isFinite(v) && Math.abs(v) <= 1e15;
    if (typeof v === "string") return v.length <= 4096;
    if (Array.isArray(v))
      return v.length <= 128 && v.every((x) => visit(x, depth + 1));
    return (
      !!v &&
      typeof v === "object" &&
      Object.keys(v).length <= 32 &&
      Object.entries(v).every(
        ([key, x]) =>
          !["__proto__", "constructor", "prototype", "__reactive"].includes(
            key,
          ) && visit(x, depth + 1),
      )
    );
  }
  return visit(value, 0);
}
const shapes = new Set(
  "Circle Ellipse Rect Line Path Polyline Polygon SvgText G".split(" "),
);
const web = /^https?:\/\/[^\s/?#@]+(?:[/?#][^\s]*)?$/i;
export function validateSurface(name, p, check) {
  if (name === "Image" || name === "Link") check(web.test(p.src ?? p.url));
  if (name === "MapMarker")
    check(Math.abs(p.lat) <= 90 && Math.abs(p.lng) <= 180);
  if (name === "Map")
    check(
      p.markers.length <= 64 && p.markers.every((m) => m?.name === "MapMarker"),
    );
  if (name === "Timer")
    check(Number.isSafeInteger(p.seconds) && p.seconds >= 0);
  if (name === "Svg" || name === "G")
    check(p.children.every((n) => shapes.has(n.name)));
  if (name === "Svg") {
    const b = p.viewBox
      .trim()
      .split(/[\s,]+/)
      .map(Number);
    check(b.length === 4 && b.every(Number.isFinite) && b[2] > 0 && b[3] > 0);
  }
}
export function surfaceSummary(name, p) {
  switch (name) {
    case "Math":
      return p.tex;
    case "Image":
      return p.alt;
    case "SearchImage":
      return p.query;
    case "YouTube":
      return p.title || "YouTube 视频";
    case "DatePicker":
      return p.value;
    case "Timer":
      return p.seconds + " 秒";
    case "XiangqiBoard":
      return ["中国象棋", p.fen, ...p.moves].filter(Boolean).join(" · ");
    case "ChessBoard":
    case "MoveList":
    case "PositionSummary":
      return p.moves.join(" ") || p.fen || "国际象棋开局";
    case "EvalBar":
      return String(p.value);
    case "ChessPiece":
      return p.piece;
    case "GameCard":
      return p.name;
    case "ElixirMeter":
      return String(p.value);
    case "DeckSummary":
    case "DeckSim":
    case "Arena":
      return p.cards.join(" · ");
    case "HtmlView":
      return p.title || "交互页面";
    default:
      return "";
  }
}
