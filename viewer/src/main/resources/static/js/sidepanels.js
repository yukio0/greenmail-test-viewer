// The panels below the header: the run info, and the problems that reading the records ran into.
// Each button opens and closes its panel, as do the Close button of the panel and Escape.
import { h, replace } from "./dom.js";
import { formatDateTime } from "./format.js";

// view() returns what the panels show: the problems, the runs, and the ID of the selected run, or
// "" for the latest runs.
export function setUpSidePanels(elements, view) {
  const drawn = { problems: "", runInfo: "" };
  const panels = {
    runInfo: {
      open: false,
      draw: drawRunInfo,
      button: elements.runInfoButton,
      element: elements.runInfoPanel,
    },
    problems: {
      open: false,
      draw: drawProblems,
      button: elements.problemsButton,
      element: elements.problemsPanel,
    },
  };
  for (const panel of Object.values(panels)) {
    panel.button.addEventListener("click", () => setPanelOpen(panel, !panel.open));
  }

  function drawProblems() {
    const { problems } = view();
    const { count, messages } = problems;
    // The panel closes with its last problem, so that later problems do not open it by themselves.
    if (count === 0) {
      panels.problems.open = false;
    }
    const open = panels.problems.open;
    const active = document.activeElement;
    const focused = elements.problemsButton === active || elements.problemsPanel.contains(active);
    elements.problemsButton.hidden = count === 0;
    elements.problemsButton.textContent = count === 1 ? "1 read problem" : `${count} read problems`;
    elements.problemsButton.setAttribute("aria-expanded", String(open));
    elements.problemsPanel.hidden = !open;
    // The last problem was removed together with its button and panel, so the focus moves to the
    // next button.
    if (focused && count === 0) {
      elements.runInfoButton.focus();
    }
    const json = JSON.stringify(problems);
    if (json === drawn.problems) {
      return;
    }
    drawn.problems = json;
    replacePanel(
      elements.problemsPanel,
      panelHeader("Some records could not be read", panels.problems),
      h("p", {
        text: "The viewer reads them again when they change. Its log has the same messages.",
      }),
      h(
        "ul",
        { className: "problems-list" },
        messages.map((message) => h("li", null, h("code", { text: message }))),
      ),
      count > messages.length
        ? h("p", { text: `And ${count - messages.length} more. See the viewer's log.` })
        : null,
    );
  }

  function drawRunInfo() {
    const open = panels.runInfo.open;
    elements.runInfoButton.setAttribute("aria-expanded", String(open));
    elements.runInfoPanel.hidden = !open;
    const { runs, run: runId } = view();
    const json = JSON.stringify([runs, runId]);
    if (!open || json === drawn.runInfo) {
      return;
    }
    drawn.runInfo = json;
    const modules = runs?.modules ?? [];
    const shown = [];
    for (const module of modules) {
      const run = runId === "" ? module.runs[0] : module.runs.find((found) => found.id === runId);
      if (run != null) {
        shown.push(runInfo(module, run, modules.length > 1));
      }
    }
    replacePanel(
      elements.runInfoPanel,
      panelHeader(runId === "" ? "Latest runs" : "Run", panels.runInfo),
      shown.length > 0 ? shown : h("p", { text: "No runs yet." }),
    );
  }

  function runInfo(module, run, withModule) {
    const unknown = "(unknown)";
    const items = [
      ["Started", formatDateTime(run.startedAt)],
      ["Finished", run.finished ? formatDateTime(run.finishedAt) : "Not finished"],
      ["Tests", String(run.testCount)],
      ["Messages", String(run.mailCount)],
      ["Failures", String(run.failureCount)],
      ["Java", run.javaVersion ?? unknown],
      ["GreenMail", run.greenMailVersion ?? unknown],
      ["Process ID", run.pid != null ? String(run.pid) : unknown],
      ["Working directory", run.workingDirectory ?? unknown, "path"],
      ["Records", `${module.path}/runs/${run.name}`, "path"],
    ];
    return h(
      "section",
      { className: "run-info" },
      withModule ? h("h3", { text: module.name }) : null,
      h(
        "dl",
        null,
        items.map(([label, value, kind]) =>
          h("div", null, h("dt", { text: label }), h("dd", { className: kind, text: value })),
        ),
      ),
    );
  }

  // The page scrolls to an opened panel. A closed panel returns the focus to its button if the
  // focus was inside it.
  function setPanelOpen(panel, open, focusButton = false) {
    const active = document.activeElement;
    const focused = panel.element.contains(active) || panel.button === active;
    panel.open = open;
    panel.draw();
    if (open) {
      const area = elements.sidePanels;
      area.scrollTop +=
        panel.element.getBoundingClientRect().top - area.getBoundingClientRect().top;
    } else if (focused || focusButton) {
      panel.button.focus();
    }
  }

  function panelHeader(title, panel) {
    return h(
      "div",
      { className: "panel-header" },
      h("h2", { text: title }),
      h("button", {
        type: "button",
        className: "button button-secondary button-small",
        text: "Close",
        onClick: () => setPanelOpen(panel, false, true),
      }),
    );
  }

  // Redraws a panel, keeping the focus on its Close button if it was in the panel.
  function replacePanel(element, ...children) {
    const focused = element.contains(document.activeElement);
    replace(element, ...children);
    if (focused) {
      element.querySelector(".panel-header button")?.focus({
        preventScroll: true,
      });
    }
  }

  function closeAll() {
    for (const panel of Object.values(panels)) {
      if (panel.open) {
        setPanelOpen(panel, false);
      }
    }
  }

  return { drawProblems, drawRunInfo, closeAll };
}
