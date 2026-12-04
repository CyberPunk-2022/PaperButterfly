import { buildMobile } from "./build-mobile.mjs";

for (const [name, core] of [["legacy", "legacy-lang-core"], ["candidate", "@openuidev/lang-core"]]) {
  await buildMobile({
    entryPoints: ["budget-compat.ts"],
    outfile: ".build/budget-" + name + ".js",
    alias: {
      "@openuidev/lang-core": core,
      zod: "legacy-zod",
    },
  });
}

await buildMobile({
  entryPoints: ["catalog-probe.mjs"],
  outfile: ".build/catalog-probe.js",
});
