import { build } from "esbuild";
import { fileURLToPath } from "node:url";

export function buildMobile(options) {
  return build({
    absWorkingDir: fileURLToPath(new URL(".", import.meta.url)),
    bundle: true,
    minify: true,
    platform: "browser",
    target: "es2018",
    format: "iife",
    globalName: "OpenUIProbe",
    ...options,
  });
}
