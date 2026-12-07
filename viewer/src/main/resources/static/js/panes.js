// Lets the panes be resized by dragging their edges, or with the arrow keys. A double click
// restores the size of the layout. The sizes are kept in this browser.
const STORAGE_KEY = "greenmail-test-viewer.pane-sizes";
const KEY_STEP = 16;
const MIN_REST = { x: 320, y: 200 };

const PANES = {
  tree: { variable: "--tree-width", axis: "x", min: 180, max: 640 },
  list: { variable: "--list-width", axis: "x", min: 220, max: 720 },
  top: { variable: "--top-height", axis: "y", min: 120, max: 1200 },
};

export function setUpPaneResizers(layout) {
  const sizes = load();
  for (const [name, pane] of Object.entries(PANES)) {
    if (typeof sizes[name] === "number") {
      layout.style.setProperty(pane.variable, `${sizes[name]}px`);
    }
  }
  const handles = [...layout.querySelectorAll("[data-resize]")];
  // Each pane also changes size with the window and with what the layout shows.
  const observer = new ResizeObserver(() => handles.forEach((handle) => showSize(layout, handle)));
  observer.observe(layout);
  for (const handle of handles) {
    const name = handle.dataset.resize ?? "";
    const pane = PANES[name];
    handle.setAttribute("aria-valuemin", String(pane.min));
    observer.observe(handle.parentElement);
    showSize(layout, handle);

    const current = () => paneSize(layout, handle);
    const resize = (size) => {
      const clamped = Math.round(Math.max(pane.min, Math.min(maxSize(layout, name), size)));
      layout.style.setProperty(pane.variable, `${clamped}px`);
      showSize(layout, handle);
      sizes[name] = clamped;
    };

    handle.addEventListener("pointerdown", (event) => {
      if (event.button !== 0) {
        return;
      }
      event.preventDefault();
      handle.setPointerCapture(event.pointerId);
      const start = pane.axis === "x" ? event.clientX : event.clientY;
      const startSize = current();
      layout.classList.add("resizing", pane.axis === "x" ? "resizing-x" : "resizing-y");
      const onMove = (move) =>
        resize(startSize + (pane.axis === "x" ? move.clientX : move.clientY) - start);
      const onEnd = () => {
        handle.removeEventListener("pointermove", onMove);
        handle.removeEventListener("pointerup", onEnd);
        handle.removeEventListener("pointercancel", onEnd);
        layout.classList.remove("resizing", "resizing-x", "resizing-y");
        save(sizes);
      };
      handle.addEventListener("pointermove", onMove);
      handle.addEventListener("pointerup", onEnd);
      handle.addEventListener("pointercancel", onEnd);
    });
    handle.addEventListener("keydown", (event) => {
      const [smaller, larger] =
        pane.axis === "x" ? ["ArrowLeft", "ArrowRight"] : ["ArrowUp", "ArrowDown"];
      const targets = {
        [smaller]: current() - KEY_STEP,
        [larger]: current() + KEY_STEP,
        Home: pane.min,
        End: pane.max,
      };
      if (!(event.key in targets)) {
        return;
      }
      event.preventDefault();
      resize(targets[event.key]);
      save(sizes);
    });
    handle.addEventListener("dblclick", () => {
      layout.style.removeProperty(pane.variable);
      delete sizes[name];
      showSize(layout, handle);
      save(sizes);
    });
  }
}

// The width of the pane of the handle, or for the top pane its height.
function paneSize(layout, handle) {
  const box = handle.parentElement.getBoundingClientRect();
  return PANES[handle.dataset.resize ?? ""].axis === "x"
    ? box.width
    : box.top - layout.getBoundingClientRect().top;
}

// The size that the pane has, which a separator that can take the focus must tell, and the largest
// that it can be given. A hidden handle is left as it is, as its pane has no size then.
function showSize(layout, handle) {
  if (handle.offsetParent != null) {
    const name = handle.dataset.resize ?? "";
    const size = Math.round(paneSize(layout, handle));
    const largest = Math.round(Math.max(PANES[name].min, maxSize(layout, name)));
    handle.setAttribute("aria-valuenow", String(size));
    // Not below the size, as a pane that a smaller window left larger can only be made smaller.
    handle.setAttribute("aria-valuemax", String(Math.max(size, largest)));
  }
}

// The largest size that leaves room for the rest of the layout.
function maxSize(layout, name) {
  const pane = PANES[name];
  return pane.axis === "x"
    ? Math.min(pane.max, layout.clientWidth - otherWidths(layout, name) - MIN_REST.x)
    : Math.min(pane.max, layout.clientHeight - MIN_REST.y);
}

function otherWidths(layout, name) {
  let sum = 0;
  for (const [other, pane] of Object.entries(PANES)) {
    const handle = layout.querySelector(`[data-resize="${other}"]`);
    if (other !== name && pane.axis === "x" && handle != null && handle.offsetParent != null) {
      sum += handle.parentElement.getBoundingClientRect().width;
    }
  }
  return sum;
}

function load() {
  try {
    const sizes = JSON.parse(localStorage.getItem(STORAGE_KEY) ?? "{}");
    return sizes != null && typeof sizes === "object" ? sizes : {};
  } catch {
    return {};
  }
}

function save(sizes) {
  try {
    localStorage.setItem(STORAGE_KEY, JSON.stringify(sizes));
  } catch {}
}
