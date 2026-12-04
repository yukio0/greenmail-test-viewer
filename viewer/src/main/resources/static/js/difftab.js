// The Diff tab: the selected mail compared with a mail that the same test sent in another run.
import { h } from "./dom.js";
import { collapse, countChanges, diffLines } from "./diff.js";
import { formatBytes, formatDateTime, formatRecipients, resultMarker } from "./format.js";

const CONTEXT_LINES = 3;

// Headers that differ in every mail, whatever the test sends.
const VOLATILE_HEADERS = new Set(["date", "message-id", "received", "resent-date", "resent-message-id"]);
const BOUNDARY = /(boundary=)("[^"]*"|[^;\s]+)/gi;
const IGNORED = "Date, Message-ID, Received and MIME boundaries";

// The last comparison, which the tab draws again when the records are checked, and its sections
// that were opened or closed by title.
let computed = { key: null, sections: null };
const toggled = new Map();

export function diffTab(message, diff, ignoreVolatile, handlers) {
  return h(
    "div",
    { className: "diff-tab", dataset: { other: diff.otherId ?? "" } },
    diffContent(message, diff, ignoreVolatile, handlers),
  );
}

function diffContent(message, diff, ignoreVolatile, handlers) {
  if (diff.messageId !== message.id || diff.status === "none" || diff.status === "loading") {
    return empty("Loading\u2026");
  }
  if (diff.status === "error") {
    return empty("The messages to compare with could not be loaded.", diff.error);
  }
  const counterparts = diff.counterparts;
  if (!counterparts.comparable) {
    return empty(
      "This message cannot be compared",
      "Only messages that a test sent, or that a test class sent outside its tests, can be compared with other runs.",
    );
  }
  if (counterparts.runs.length === 0) {
    return empty(
      "No other run to compare with",
      `No other run that is kept has messages from ${
        message.phase === "test" ? "this test" : "this test class outside its tests"
      }. The extension keeps the number of runs set by greenmail.testviewer.keep-runs.`,
    );
  }
  const run = counterparts.runs.find((found) => found.id === diff.runId) ?? null;
  return [toolbar(counterparts.runs, run, diff.otherId, ignoreVolatile, handlers), comparison(message, run, diff, ignoreVolatile)];
}

function toolbar(runs, run, otherId, ignoreVolatile, handlers) {
  const runSelect = h(
    "select",
    {
      id: "diff-run",
      dataset: { focus: "compare-run" },
      onChange: () => handlers.onCompareRun(runSelect.value),
    },
    runGroup("Earlier runs", runs.filter((found) => found.earlier)),
    // Closest first, like the earlier runs.
    runGroup("Later runs", runs.filter((found) => !found.earlier).reverse()),
  );
  runSelect.value = run?.id ?? "";
  const messages = run?.messages ?? [];
  const messageSelect = h(
    "select",
    {
      id: "diff-message",
      dataset: { focus: "compare-message" },
      disabled: messages.length < 2,
      title: messages.length < 2 ? "The test sent one message in this run." : null,
      onChange: () => handlers.onCompareMessage(messageSelect.value),
    },
    messages.map((found, index) =>
      h("option", {
        value: found.id,
        text: `${index + 1}. ${found.subject ?? "(no subject)"} \u2192 ${formatRecipients(found.to)}`,
      }),
    ),
  );
  messageSelect.value = otherId ?? "";
  const ignore = h("input", {
    type: "checkbox",
    checked: ignoreVolatile,
    dataset: { focus: "ignore-volatile" },
    onChange: () => handlers.onIgnoreVolatile(ignore.checked),
  });
  return h(
    "div",
    { className: "diff-toolbar" },
    // Not around the lists, so that their names do not include the chosen options.
    h("span", { className: "diff-field" }, h("label", { for: "diff-run", text: "Compare with" }), runSelect),
    h("span", { className: "diff-field" }, h("label", { for: "diff-message", text: "Message" }), messageSelect),
    h(
      "label",
      { className: "diff-option", title: `Leaves out ${IGNORED}, which differ in every message.` },
      ignore,
      h("span", { text: "Ignore headers that change every time" }),
    ),
  );
}

function runGroup(label, runs) {
  if (runs.length === 0) {
    return null;
  }
  return h(
    "optgroup",
    { label },
    runs.map((run) =>
      h("option", {
        value: run.id,
        text: [
          `${formatDateTime(run.startedAt)}${run.finished ? "" : " (not finished)"}`,
          run.testResult != null ? resultMarker(run.testResult).label : null,
          run.messages.length === 1 ? "1 message" : `${run.messages.length} messages`,
        ]
          .filter((part) => part != null)
          .join(" \u00b7 "),
      }),
    ),
  );
}

function comparison(message, run, diff, ignoreVolatile) {
  const other = diff.other;
  switch (other.status) {
    case "loaded":
      break;
    case "gone":
      return empty(
        "The message to compare with is no longer available.",
        "Its records were deleted, for example when old runs were cleaned up. Choose another run.",
      );
    case "error":
      return empty("The message to compare with could not be loaded.", other.error);
    default:
      return empty("Loading\u2026");
  }
  const key = JSON.stringify([message.id, other.message.id, ignoreVolatile]);
  if (computed.key !== key) {
    computed = { key, sections: sections(other.message, message, ignoreVolatile) };
    toggled.clear();
  }
  const changed = computed.sections.filter((section) => section.added + section.removed > 0);
  return h(
    "div",
    { className: "diff-scroll" },
    h(
      "div",
      { className: "diff-heading" },
      h(
        "p",
        { className: "diff-overview" },
        changed.length === 0
          ? `No differences${ignoreVolatile ? `, leaving out ${IGNORED}` : ""}.`
          : `Differences in ${changed.map((section) => section.title).join(", ")}.`,
      ),
      h(
        "p",
        { className: "diff-legend" },
        h(
          "span",
          { className: "diff-legend-item removed" },
          h("span", { className: "diff-sign", text: "\u2212" }),
          `The message of ${run == null ? "the other run" : `the run of ${formatDateTime(run.startedAt)}`}`,
        ),
        h(
          "span",
          { className: "diff-legend-item added" },
          h("span", { className: "diff-sign", text: "+" }),
          `This message, of the run of ${formatDateTime(message.run.startedAt)}`,
        ),
      ),
    ),
    computed.sections.map(sectionView),
  );
}

// "before" is the other mail, so that the lines of this one are the added ones.
function sections(before, after, ignoreVolatile) {
  return [
    section("Summary", summary(before), summary(after), "a summary"),
    section("Text", before.textBody, after.textBody, "a text body"),
    section("HTML Source", htmlLines(before.htmlSource), htmlLines(after.htmlSource), "an HTML body"),
    section("Attachments", attachments(before), attachments(after), "attachments"),
    section("Headers", headers(before, ignoreVolatile), headers(after, ignoreVolatile), "headers"),
  ];
}

function section(title, before, after, what) {
  if (before == null && after == null) {
    return { title, lines: null, added: 0, removed: 0, note: `Neither message has ${what}.` };
  }
  const lines = diffLines(before ?? "", after ?? "");
  const note =
    before == null
      ? `Only this message has ${what}.`
      : after == null
        ? `Only the other message has ${what}.`
        : null;
  return { title, lines, note, ...countChanges(lines) };
}

function summary(message) {
  return [
    `Subject: ${message.subject ?? "(no subject)"}`,
    `From: ${message.from ?? "(unknown)"}`,
    `To: ${formatRecipients(message.to)}`,
    `Cc: ${formatRecipients(message.cc)}`,
    `Bcc: ${formatRecipients(message.bcc)}`,
    `Reply-To: ${formatRecipients(message.replyTo)}`,
  ].join("\n");
}

// One tag per line where tags follow each other, so that HTML written on one line is not one
// changed line.
function htmlLines(html) {
  return html == null ? null : html.replace(/></g, ">\n<");
}

function attachments(message) {
  if (message.attachments.length === 0) {
    return null;
  }
  return message.attachments
    .map((attachment) =>
      [
        attachment.fileName ?? "(unnamed)",
        attachment.contentType.split(";")[0].trim(),
        formatBytes(attachment.size),
        attachment.inlineImage ? "inline image" : null,
      ]
        .filter((part) => part != null)
        .join(" \u00b7 "),
    )
    .join("\n");
}

function headers(message, ignoreVolatile) {
  return message.headers
    .filter((header) => !ignoreVolatile || !VOLATILE_HEADERS.has(header.name.toLowerCase()))
    .map((header) => {
      // Folded values on one line.
      const value = header.value.replace(/\r?\n[ \t]*/g, " ");
      return `${header.name}: ${ignoreVolatile ? value.replace(BOUNDARY, "$1(varies)") : value}`;
    })
    .join("\n");
}

function sectionView(section) {
  const changed = section.added + section.removed > 0;
  const details = h(
    "details",
    {
      className: changed ? "diff-section changed" : "diff-section",
      open: toggled.get(section.title) ?? changed,
      onToggle: () => toggled.set(section.title, details.open),
    },
    h(
      "summary",
      null,
      h("span", { className: "diff-section-title", text: section.title }),
      changeCount(section),
    ),
    section.note != null ? h("p", { className: "diff-note", text: section.note }) : null,
    section.lines != null && section.lines.length > 0 ? linesView(section.lines) : null,
  );
  return details;
}

function changeCount(section) {
  if (section.lines == null) {
    return h("span", { className: "diff-count", text: "None" });
  }
  if (section.added + section.removed === 0) {
    return h("span", { className: "diff-count", text: "No changes" });
  }
  return h(
    "span",
    { className: "diff-count" },
    section.added > 0 ? h("span", { className: "diff-count-added", text: `+${section.added}` }) : null,
    section.removed > 0
      ? h("span", { className: "diff-count-removed", text: `\u2212${section.removed}` })
      : null,
  );
}

function linesView(lines) {
  return h(
    "div",
    { className: "diff-lines" },
    collapse(lines, CONTEXT_LINES).map((item) => (item.kind === "skipped" ? skipped(item.lines) : lineView(item))),
  );
}

function lineView(line) {
  const label = line.kind === "added" ? "Added: " : line.kind === "removed" ? "Removed: " : "";
  return h(
    "div",
    { className: `diff-line ${line.kind}` },
    h("span", { className: "diff-number", text: line.before ?? "" }),
    h("span", { className: "diff-number", text: line.after ?? "" }),
    h("span", {
      className: "diff-sign",
      "aria-hidden": "true",
      text: line.kind === "added" ? "+" : line.kind === "removed" ? "\u2212" : "",
    }),
    h(
      "span",
      { className: "diff-text" },
      label !== "" ? h("span", { className: "visually-hidden", text: label }) : null,
      line.parts != null
        ? line.parts.map((part) => (part.changed ? h("mark", { text: part.text }) : part.text))
        : line.text,
    ),
  );
}

function skipped(lines) {
  const button = h("button", {
    type: "button",
    className: "diff-skipped",
    text: lines.length === 1 ? "Show 1 unchanged line" : `Show ${lines.length} unchanged lines`,
    onClick: () => {
      const shown = lines.map(lineView);
      button.replaceWith(...shown);
      // The button is gone, so the focus moves to the first line that it showed.
      shown[0].setAttribute("tabindex", "-1");
      shown[0].focus();
    },
  });
  return button;
}

function empty(title, description) {
  return h(
    "div",
    { className: "empty-detail" },
    h("h3", { text: title }),
    description != null ? h("p", { text: description }) : null,
  );
}
