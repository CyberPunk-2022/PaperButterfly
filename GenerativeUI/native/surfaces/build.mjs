import { build } from "esbuild";
import { readFile, writeFile } from "node:fs/promises";
import { join } from "node:path";
import { fileURLToPath } from "node:url";
const dir = fileURLToPath(new URL(".", import.meta.url));
export async function buildSurfaces(out, glyphs) {
  const graphicNames = [
    "swords",
    "sparkles",
    "castle",
    "feather",
    "rotate-ccw",
    "check-circle-2",
    "alert-triangle",
    "refresh-cw",
    "shield-check",
    "shield-alert",
    "chevron-right",
    "chevron-left",
    "lightbulb",
    "undo-2",
    "flag",
  ];
  const atlas = Object.fromEntries(
    await Promise.all(
      graphicNames.map(async (n) => {
        const svg = await readFile(
          new URL(
            "../../../node_modules/lucide-static/icons/" + n + ".svg",
            import.meta.url,
          ),
          "utf8",
        );
        return [
          n,
          svg
            .slice(svg.indexOf("<svg"))
            .replace(/width="24"|height="24"/g, (m) => m.replace("24", "100%")),
        ];
      }),
    ),
  );
  for (const group of ["general", "math", "map", "chess", "coach", "xiangqi"]) {
    const { outputFiles } = await build({
      entryPoints: [join(dir, "host.jsx")],
      outfile: "surface.js",
      write: false,
      bundle: true,
      minify: true,
      format: "iife",
      jsx: "automatic",
      target: ["safari16", "chrome100"],
      alias: { "surface-views": join(dir, group + ".jsx") },
      loader: {
        ".woff2": "dataurl",
        ".woff": "dataurl",
        ".ttf": "dataurl",
        ".png": "dataurl",
      },
      plugins: [
        {
          name: "mobile-katex-fonts",
          setup(plugin) {
            plugin.onLoad({ filter: /katex\.min\.css$/ }, async ({ path }) => ({
              contents: (await readFile(path, "utf8")).replace(
                /,url\([^)]*\.woff\) format\("woff"\),url\([^)]*\.ttf\) format\("truetype"\)/g,
                "",
              ),
              loader: "css",
              resolveDir: fileURLToPath(
                new URL("../../../node_modules/katex/dist/", import.meta.url),
              ),
            }));
          },
        },
      ],
      define: {
        "process.env.NODE_ENV": '"production"',
        __GLYPHS__: JSON.stringify(group === "map" ? glyphs : atlas),
      },
    });
    const css = outputFiles.find((f) => f.path.endsWith(".css")).text;
    const js = outputFiles
      .find((f) => f.path.endsWith(".js"))
      .text.replace(/<\/script/gi, "<\\/script");
    let font = "";
    if (group === "map") {
      const bytes = await readFile(
        new URL(
          "../../../node_modules/lucide-static/font/lucide.woff2",
          import.meta.url,
        ),
      );
      font =
        "@font-face{font-family:lucide;src:url(data:font/woff2;base64," +
        bytes.toString("base64") +
        ")}";
    }
    await writeFile(
      join(out, "openui-" + group + ".html"),
      '<!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><style>' +
        font +
        css +
        '</style></head><body><div id="root"></div><script>' +
        js +
        "</script></body></html>",
    );
  }
}
