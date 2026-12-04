import { useMemo, useState, useRef, useEffect } from "react";
import { jsx } from "react/jsx-runtime";
const CDNS =
  "https://cdn.jsdelivr.net https://unpkg.com https://cdnjs.cloudflare.com https://esm.sh";
const CSP = [
  "default-src 'none'",
  `script-src 'unsafe-inline' ${CDNS}`,
  `style-src 'unsafe-inline' ${CDNS} https://fonts.googleapis.com`,
  "font-src https://fonts.gstatic.com data:",
  "img-src data: blob: https:",
  "media-src data: blob:",
  `connect-src ${CDNS}`,
  "frame-src 'none'",
  "form-action 'none'",
  "base-uri 'none'",
].join("; ");
const MIN_HEIGHT = 80;
const MAX_HEIGHT = 2400;
const AUTO_START = 360;
const REPORTER = `<script>(function(){var last=0;function send(){var h=Math.ceil(document.documentElement.getBoundingClientRect().height);if(Math.abs(h-last)>1){last=h;parent.postMessage({type:"openui-intelligent-html-view-height",height:h},"*")}}addEventListener("message",function(e){if(e.source===parent&&e.data==="openui-intelligent-html-view-measure"){last=0;send()}});addEventListener("load",send);new ResizeObserver(send).observe(document.documentElement);send()})()<\/script>`;
function documentFor(html, scheme) {
  return `<!doctype html><meta charset="utf-8"><meta http-equiv="Content-Security-Policy" content="${CSP}"><meta name="viewport" content="width=device-width,initial-scale=1"><style>:root{color-scheme:${scheme}}html,body{margin:0}body{font:14px/1.5 -apple-system,BlinkMacSystemFont,"Segoe UI",Roboto,Helvetica,Arial,sans-serif}</style>${REPORTER}${html}`;
}
/** A sandboxed HTML page with inline JS, for games and canvas. */
function HtmlView({ html, height, title, pending }) {
  const frame = useRef(null);
  const scheme = document.documentElement.dataset.theme;
  const fixed =
    typeof height === "number" && height > 0
      ? Math.min(MAX_HEIGHT, Math.max(MIN_HEIGHT, height))
      : null;
  const [measured, setMeasured] = useState(null);
  const srcDoc = useMemo(() => documentFor(html, scheme), [html, scheme]);
  useEffect(() => {
    if (fixed) return;
    const onMessage = (event) => {
      if (event.source !== frame.current?.contentWindow) return;
      const data = event.data;
      if (
        data?.type === "openui-intelligent-html-view-height" &&
        typeof data.height === "number" &&
        Number.isFinite(data.height)
      )
        setMeasured(Math.min(MAX_HEIGHT, Math.max(MIN_HEIGHT, data.height)));
    };
    window.addEventListener("message", onMessage);
    frame.current?.contentWindow?.postMessage(
      "openui-intelligent-html-view-measure",
      "*",
    );
    return () => window.removeEventListener("message", onMessage);
  }, [fixed]);
  const boxHeight = fixed ?? measured ?? AUTO_START;
  return /* @__PURE__ */ jsx("div", {
    className: "interactive",
    style: { height: boxHeight },
    children: pending
      ? /* @__PURE__ */ jsx("div", {
          className: "pending",
          children: "Preparing the interactive view…",
        })
      : /* @__PURE__ */ jsx("iframe", {
          ref: frame,
          className: "interactive-frame",
          title: title || "Interactive view",
          sandbox: "allow-scripts",
          srcDoc,
          referrerPolicy: "no-referrer",
          loading: "lazy",
        }),
  });
}

export { HtmlView };
