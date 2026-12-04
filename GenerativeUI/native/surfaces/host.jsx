import { Component, useLayoutEffect } from "react";
import { createRoot } from "react-dom/client";
import { Field } from "./bridge";
import * as views from "surface-views";
import "./upstream/components/theme.css";
import "./surface.css";
document.documentElement.style.setProperty(
  "--arena-width",
  Math.max(190, Math.min(380, ((screen.height - 240) * 360) / 808)) + "px",
);
const root = createRoot(document.getElementById("root"));
let binding,
  active = false,
  presented = false,
  pending;
window.takeSurfaceUpdate = () => {
  const update = { height: document.getElementById("root").offsetHeight, presented };
  if (pending) update.change = pending;
  pending = undefined;
  return JSON.stringify(update);
};
function notify(value) {
  const change =
    value !== undefined && active && binding ? { binding, value } : undefined;
  if (window.webkit?.messageHandlers?.surface) {
    const height = document.getElementById("root").offsetHeight;
    window.webkit.messageHandlers.surface.postMessage(
      change ? { height, presented, change } : { height, presented },
    );
  } else {
    if (change) pending = change;
    console.debug("PaperButterfly surface updated");
  }
}
new ResizeObserver(() => notify()).observe(document.getElementById("root"));
function change(value) {
  if (active && binding) notify(value);
}
class Boundary extends Component {
  state = { failed: false };
  static getDerivedStateFromError() {
    return { failed: true };
  }
  render() {
    return this.state.failed ? (
      <small>此内容暂时无法显示</small>
    ) : (
      this.props.children
    );
  }
}
// A committed component can be intentionally empty, for example Celebration(false).
function MountedSurface({ children }) {
  useLayoutEffect(() => {
    presented = true;
    notify();
  }, []);
  return children;
}
window.showSurface = (node, dark, enabled) => {
  binding = node.props.binding;
  active = enabled;
  const theme = dark ? "dark" : "light";
  document.documentElement.dataset.theme = theme;
  document.documentElement.style.colorScheme = theme;
  const View = views[node.name] || views[["Sh", "ape"].join("")];
  root.render(
    <MountedSurface>
      <Boundary key={node.name}>
        <Field.Provider value={{ enabled, change }}>
          <section
            inert={!enabled}
            aria-label={node.props.label ?? node.props.title}
          >
            <View node={node} props={node.props} />
          </section>
        </Field.Provider>
      </Boundary>
    </MountedSurface>,
  );
};
