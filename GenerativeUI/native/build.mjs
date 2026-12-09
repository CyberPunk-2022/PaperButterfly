import { mobilePrompt } from "./prompt.mjs";
import { build } from "esbuild";
import { fileURLToPath } from "node:url";
import { readFile, mkdir, writeFile, copyFile } from "node:fs/promises";
import { join, resolve } from "node:path";
import {
  names,
  calls,
  mainNames,
  chessNames,
  coachNames,
  addMobileChartLayout,
} from "./catalog.mjs";
const out = resolve(process.argv[2]);
await mkdir(out, { recursive: true });
const specs = await Promise.all(
  ["spec", "chess-spec", "coach-spec"].map(async (file) =>
    JSON.parse(
      await readFile(
        new URL(
          "../../contracts/openui/upstream/" + file + ".json",
          import.meta.url,
        ),
      ),
    ),
  ),
);
specs.push(
  JSON.parse(
    await readFile(
      new URL(
        "../../contracts/openui/extensions/xiangqi.json",
        import.meta.url,
      ),
    ),
  ),
);
const merge = (key) => Object.assign({}, ...specs.map((s) => s.schema[key]));
const spec = {
  components: Object.assign({}, ...specs.map((s) => s.components)),
  schema: {
    ...specs[0].schema,
    properties: merge("properties"),
    $defs: merge("$defs"),
    functions: merge("functions"),
  },
};
addMobileChartLayout(spec);
const iconDir = new URL("../../node_modules/lucide-static/", import.meta.url);
const icons = JSON.parse(await readFile(new URL("font/info.json", iconDir)));
const glyphs = Object.fromEntries(
  Object.entries(icons).map(([name, entry]) => [
    name,
    String.fromCodePoint(parseInt(entry.encodedCode.slice(1), 16)),
  ]),
);
await copyFile(
  new URL("font/lucide.ttf", iconDir),
  join(out, "openui-lucide.ttf"),
);
await copyFile(
  new URL("LICENSE", iconDir),
  join(out, "openui-lucide-license.txt"),
);
const keep = (object, keys) =>
  Object.fromEntries(
    keys.filter((k) => k in object).map((k) => [k, object[k]]),
  );
const schema = {
  ...spec.schema,
  properties: keep(spec.schema.properties, names),
  $defs: keep(spec.schema.$defs, [...names, "ActionExpression"]),
  functions: keep(spec.schema.functions, calls),
  actions: spec.schema.actions,
};
for (const [i, suffix, group] of [
  [0, "", mainNames],
  [1, "-chess", [...mainNames, ...chessNames]],
  [2, "-coach", [...mainNames, ...coachNames]],
  [0, "-xiangqi", [...mainNames, "XiangqiBoard"]],
]) {
  for (const [profile, hidden] of [
    ["", []],
    ["-no-search", ["SearchImage"]],
    ["-offline", ["SearchImage", "Image", "Map", "MapMarker", "YouTube"]],
  ]) {
    for (const language of ["zh-Hans", "en"]) {
      const locale = language === "en" ? "-en" : "";
      await writeFile(
        join(out, "openui" + suffix + profile + locale + "-prompt.txt"),
        mobilePrompt(
          { ...specs[i], components: spec.components },
          group.filter((n) => !hidden.includes(n)),
          suffix.slice(1),
          language,
        ),
      );
    }
  }
}
if (process.argv.includes("--ios")) {
  const catalog = JSON.parse(await readFile(new URL(
    "../../Packages/PaperButterflyCore/Sources/PaperButterflyCore/Resources/app-localization.json",
    import.meta.url,
  )));
  for (const language of ["zh-Hans", "en"]) {
    const directory = join(out, language + ".lproj");
    await mkdir(directory, { recursive: true });
    const entries = Object.entries(catalog.strings).map(([source, translation]) =>
      JSON.stringify(source) + " = " + JSON.stringify(language === "en" ? translation : source) + ";");
    await writeFile(join(directory, "Localizable.strings"), entries.join("\n") + "\n");
  }
}
await build({
  entryPoints: [fileURLToPath(new URL("runtime.mjs", import.meta.url))],
  bundle: true,
  format: "iife",
  globalName: "PaperButterflyOpenUI",
  platform: "browser",
  target: "es2019",
  minify: true,
  legalComments: "eof",
  define: {
    __OPENUI_SCHEMA__: JSON.stringify(schema),
    __OPENUI_GLYPHS__: JSON.stringify(glyphs),
  },
  outfile: join(out, "openui-runtime.js"),
});
import { buildSurfaces } from "./surfaces/build.mjs";
await buildSurfaces(out, glyphs);
await writeFile(join(out, "openui-html-search.html"),
  await readFile(new URL("./html-search.html", import.meta.url)));

const thirdParty = await Promise.all(
  [
    "react",
    "react-dom",
    "chess.js",
    "@weshell/xiangqi.js",
    "leaflet",
    "katex",
    "lucide-static",
    "parse5",
    "entities",
  ].map(
    async (name) =>
      name +
      "\n" +
      (await readFile(
        new URL("../../node_modules/" + name + "/LICENSE", import.meta.url),
        "utf8",
      )),
  ),
);
for (const [name, relative] of [
  ["Open Intelligent UI", "surfaces/upstream/LICENSE"],
  ["OpenUI Intelligent UI Library", "upstream-functions/LICENSE"],
]) {
  thirdParty.push(
    name + "\n" + (await readFile(new URL(relative, import.meta.url), "utf8")),
  );
}
await writeFile(join(out, "openui-licenses.txt"), thirdParty.join("\n\n"));
