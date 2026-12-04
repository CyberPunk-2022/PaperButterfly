import { stateValue } from "./surface-contract.mjs";
import { evaluate } from "@openuidev/lang-core";
import { RE2JS } from "re2js";

const assert = (condition) => {
  if (!condition) throw Error("Invalid control");
};
export function fieldError(rules, value) {
  if (!rules) return "";
  const text = String(value ?? "").trim();
  if (rules.required && (!text || value === false)) return "此项为必填";
  if (!text) return "";
  if (rules.email && !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(text))
    return "请输入有效邮箱";
  if (rules.url && !/^https?:\/\/[^\s/?#]+(?:[/?#][^\s]*)?$/i.test(text))
    return "请输入有效网址";
  const n = Number(text);
  if (
    (rules.numeric || rules.min != null || rules.max != null) &&
    !Number.isFinite(n)
  )
    return "请输入数字";
  if (n < rules.min) return "最小值为 " + rules.min;
  if (n > rules.max) return "最大值为 " + rules.max;
  if (text.length < rules.minLength)
    return "至少需要 " + rules.minLength + " 个字符";
  if (text.length > rules.maxLength)
    return "最多允许 " + rules.maxLength + " 个字符";
  if (rules.pattern != null) {
    assert(typeof rules.pattern === "string" && rules.pattern.length <= 256);
    if (!RE2JS.compile(rules.pattern).test(text)) return "格式不符合要求";
  }
  return "";
}

// Resolve actions into inert data. Only a native control's tap handler dispatches them.
export function actions(action, label, defaults, state, ctx) {
  const steps = action?.steps ?? [action ?? { type: "continue_conversation" }];
  assert(Array.isArray(steps) && steps.length > 0 && steps.length <= 16);
  const local = { ...state };
  return steps.map((step) => {
    switch (step.type) {
      case "reset": {
        const targets = step.targets?.length
          ? step.targets
          : Object.keys(defaults);
        assert(targets.every((key) => Object.hasOwn(defaults, key)));
        for (const key of targets) local[key] = defaults[key];
        return { type: "reset", targets };
      }
      case "set": {
        assert(Object.hasOwn(defaults, step.target));
        const value = evaluate(step.valueAST, {
          ...ctx,
          getState: (key) => local[key],
        });
        assert(stateValue(value));
        local[step.target] = value;
        return { type: "set", target: step.target, value };
      }
      case "continue_conversation": {
        const text = step.message || step.context || label;
        assert(typeof text === "string" && text.trim() && text.length <= 4096);
        return { type: "send", text };
      }
      case "open_url":
        assert(
          typeof step.url === "string" &&
            /^https?:\/\/[^\s/?#]+(?:[/?#][^\s]*)?$/i.test(step.url),
        );
        return { type: "open", text: step.url };
      case "CopyToClipboard":
      case "custom_action":
        assert(
          step.type === "CopyToClipboard" || step.name === "CopyToClipboard",
        );
        assert(
          typeof step.params?.text === "string" &&
            step.params.text.length <= 4096,
        );
        return { type: "copy", text: step.params.text };
      default:
        throw Error("Unknown action");
    }
  });
}

// Attach each submitted form's own fields. A nested form has its own scope.
export function wireForms(root, defaults) {
  function visit(item, parent) {
    if (!item || typeof item !== "object") return;
    if (Array.isArray(item)) {
      for (const child of item) visit(child, parent);
      return;
    }
    if (!item.name || !item.props) return;
    const p = item.props;
    const scope =
      item.name === "Form" ? { fields: new Map(), buttons: [] } : parent;
    if (p.binding) {
      const value =
        p.checked ?? p.value ?? p.seconds ?? p.selected ?? p.moves ?? null;
      const error = fieldError(p.rules, value);
      if (error) p.error = error;
      scope?.fields.set(p.binding, {
        label: p.label || p.binding.slice(1),
        value,
        rules: p.rules,
      });
    }
    if (scope && p.plan?.some((step) => step.type === "send"))
      scope.buttons.push(p);
    for (const key of [
      "children",
      "items",
      "text",
      "rows",
      "front",
      "back",
      "content",
      "trigger",
    ])
      visit(p[key], scope);
    if (item.name !== "Form") return;
    for (const button of scope.buttons) {
      const values = Object.fromEntries(
        [...scope.fields].map(([key, field]) => [key.slice(1), field.value]),
      );
      for (const step of button.plan) {
        if (step.type === "set" && scope.fields.has(step.target))
          values[step.target.slice(1)] = step.value;
        if (step.type === "reset")
          for (const key of step.targets) {
            if (scope.fields.has(key)) values[key.slice(1)] = defaults[key];
          }
        if (step.type !== "send") continue;
        const errors = [];
        for (const [key, field] of scope.fields) {
          const error = fieldError(field.rules, values[key.slice(1)]);
          if (error) errors.push(field.label + "：" + error);
        }
        if (errors.length) button.formError = errors.join("\n");
        if (scope.fields.size) step.text += "\n" + JSON.stringify(values);
      }
    }
  }
  visit(root, null);
}
