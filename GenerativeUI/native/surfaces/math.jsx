import katex from "katex";
import "katex/dist/katex.min.css";
export const Math = ({ props: p }) => (
  <div
    className="formula"
    aria-label={p.tex}
    dangerouslySetInnerHTML={{
      __html: katex.renderToString(p.tex, {
        throwOnError: false,
        trust: false,
        displayMode: !p.inline,
        maxExpand: 500,
      }),
    }}
  />
);
