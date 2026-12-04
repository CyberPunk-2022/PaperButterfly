import { useContext, useEffect, useRef, useState } from "react";
import { Field } from "./bridge";
import { HtmlView as IsolatedHTML } from "./HtmlView.mjs";
export const HtmlView = ({ props: p }) => <IsolatedHTML {...p} />;
const theme = {
  ink: "currentColor",
  default: "currentColor",
  muted: "var(--iui-muted)",
  primary: "#4774b4",
  info: "#3978aa",
  success: "#38835d",
  danger: "#b74650",
  warning: "#a06b21",
  neutral: "#80858d",
  canvas: "var(--iui-canvas)",
  surface: "var(--iui-surface)",
  faint: "var(--iui-faint)",
  purple: "#8a69b6",
  pink: "#c56f9e",
  chart1: "#4387c5",
  chart2: "#419585",
  chart3: "#9366b7",
  chart4: "#ca833d",
  chart5: "#c36681",
  chart6: "#529cab",
};
const paint = (s) => theme[s] || (s && !/url\s*\(/i.test(s) ? s : undefined);
const tags = {
  Circle: "circle",
  Ellipse: "ellipse",
  Rect: "rect",
  Line: "line",
  Path: "path",
  Polyline: "polyline",
  Polygon: "polygon",
  SvgText: "text",
  G: "g",
};
function shape({ name, props: p }, i) {
  const Tag = tags[name];
  if (!Tag) return null;
  const {
    children,
    text,
    size,
    anchor,
    weight,
    fill,
    stroke,
    surfaceGroup,
    ...geometry
  } = p;
  return (
    <Tag
      key={i}
      {...geometry}
      fill={
        paint(fill) ??
        (name === "Line" || name === "Polyline" ? "none" : undefined)
      }
      stroke={
        paint(stroke) ??
        (["Line", "Polyline", "Path"].includes(name)
          ? "currentColor"
          : undefined)
      }
      fontSize={size}
      textAnchor={anchor}
      fontWeight={{ medium: 500, semibold: 600 }[weight] ?? weight}
    >
      {children?.map(shape) ?? text}
    </Tag>
  );
}
export const Svg = ({ props: p }) => (
  <svg
    role="img"
    aria-label={p.label ?? "图形"}
    viewBox={p.viewBox}
    fill="currentColor"
    width={p.width ?? "100%"}
    height={p.height}
    style={{ maxWidth: "100%", display: "block" }}
  >
    {p.children.map(shape)}
  </svg>
);
export const Shape = ({ node }) => (
  <Svg props={{ viewBox: "0 0 100 100", width: 150, children: [node] }} />
);
export function DatePicker({ props: p }) {
  const f = useContext(Field);
  return (
    <label>
      {p.label}
      <input
        type="date"
        value={p.value}
        min={p.min}
        max={p.max}
        disabled={!f.enabled}
        onChange={(e) => f.change(e.target.value)}
      />
      {p.error && <small>{p.error}</small>}
    </label>
  );
}
export function Timer({ props: p }) {
  const f = useContext(Field),
    [running, setRunning] = useState(false),
    initial = useRef(null),
    live = useRef(p.seconds);
  live.current = p.seconds;
  useEffect(() => {
    if (!running || !f.enabled) return;
    const id = setInterval(() => {
      const next = Math.max(0, live.current - 1);
      live.current = next;
      f.change(next);
      if (!next) setRunning(false);
    }, 1000);
    return () => clearInterval(id);
  }, [running, f.enabled]);
  return (
    <div>
      {p.label && <label>{p.label}</label>}
      <div className="clock" role="timer">
        {Math.floor(p.seconds / 60)}:{String(p.seconds % 60).padStart(2, "0")}
      </div>
      <button
        disabled={!p.seconds || !f.enabled}
        onClick={() => {
          initial.current ??= p.seconds;
          setRunning(!running);
        }}
      >
        {running ? "暂停" : "开始"}
      </button>{" "}
      <button
        disabled={initial.current == null || !f.enabled}
        onClick={() => {
          setRunning(false);
          f.change(initial.current);
          initial.current = null;
        }}
      >
        重置
      </button>
    </div>
  );
}
export function YouTube({ props: p }) {
  const id =
    /(?:youtu\.be\/|[?&]v=|\/embed\/|\/shorts\/)([\w-]{11})|^([\w-]{11})$/
      .exec(p.video)
      ?.slice(1)
      .find(Boolean);
  const [play, setPlay] = useState(false);
  return id ? (
    <div>
      {play ? (
        <iframe
          className="video"
          title={p.title || "YouTube"}
          src={
            "https://www.youtube-nocookie.com/embed/" +
            id +
            "?playsinline=1&autoplay=1"
          }
          referrerPolicy="strict-origin-when-cross-origin"
          allow="autoplay; encrypted-media; fullscreen"
          allowFullScreen
        />
      ) : (
        <button className="video poster" onClick={() => setPlay(true)}>
          <img src={"https://i.ytimg.com/vi/" + id + "/hqdefault.jpg"} alt="" />
          <span>▶　{p.title || "播放视频"}</span>
        </button>
      )}
      <a href={"https://www.youtube.com/watch?v=" + id}>在 YouTube 打开</a>
    </div>
  ) : (
    <small>视频地址不可用</small>
  );
}
export function Celebration({ props: p }) {
  const [fire, setFire] = useState(false);
  useEffect(() => {
    if (!p.when) {
      setFire(false);
      return;
    }
    setFire(true);
    const id = setTimeout(() => setFire(false), 2600);
    return () => clearTimeout(id);
  }, [p.when]);
  return fire ? (
    <div className="confetti" role="img" aria-label="庆祝">
      {Array.from({ length: 45 }, (_, i) => (
        <i
          key={i}
          style={{
            left: ((i * 37) % 100) + "%",
            background: "hsl(" + i * 47 + " 70% 55%)",
            animationDelay: -(i % 9) / 9 + "s",
          }}
        />
      ))}
    </div>
  ) : null;
}
