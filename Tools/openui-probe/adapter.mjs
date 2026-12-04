import { markReactive } from "@openuidev/lang-core";
export { action, defineFunction, tagSchemaId } from "@openuidev/lang-core";
export function reactive(schema) {
  markReactive(schema);
  return schema;
}
