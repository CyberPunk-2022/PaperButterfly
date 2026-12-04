import { buildMobile } from "./build-mobile.mjs";
import { resolve } from "node:path";

// The pinned UI schemas import React helpers and a Markdown view. The
// simulator needs only schema metadata and function implementations.
await buildMobile({
  entryPoints: ["probe.mjs"],
  outfile: ".build/probe.js",
  plugins: [{
    name: "schema-only",
    setup(builder) {
      builder.onResolve({ filter: /^@openuidev\/react-lang$/ }, ({ importer }) => {
        if (importer.includes("/@openuidev/intelligent-ui-library/")) {
          return { path: resolve("adapter.mjs") };
        }
      });
      builder.onResolve({ filter: /\/markdownBlocks\.mjs$/ }, ({ importer }) => {
        if (importer.includes("/@openuidev/intelligent-ui-library/")) {
          return { path: "markdown", namespace: "view" };
        }
      });
      builder.onLoad({ filter: /^markdown$/, namespace: "view" }, () => ({
        contents: 'export function inline() { throw new Error("Unexpected Web renderer call"); }',
        loader: "js",
      }));
    },
  }],
});
