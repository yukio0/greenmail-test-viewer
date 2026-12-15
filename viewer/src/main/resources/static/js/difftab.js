// The Diff tab: the selected mail compared with a mail that the same test sent in another run.
import { append, h } from "./dom.js";
import { collapse, countChanges, diffLines, splitLines } from "./diff.js";
import { formatDateTime, formatRecipients, resultMarker } from "./format.js";

const CONTEXT_LINES = 3;

// The sizes of attachments in bytes, grouped like the rest of the English text.
const BYTES = new Intl.NumberFormat("en-US");
// Two different contents start with the same 16 hexadecimal digits of their SHA-256 with a chance
// of one in 2^64, which is short enough to read.
const HASH_LENGTH = 16;

// Headers that differ in every mail, whatever the test sends. The text that says what is left out
// names them all.
const VOLATILE_NAMES = ["Date", "Message-ID", "Received", "Resent-Date", "Resent-Message-ID"];
const VOLATILE_HEADERS = new Set(VOLATILE_NAMES.map((name) => name.toLowerCase()));
const BOUNDARY = /(boundary=)("[^"]*"|[^;\s]+)/gi;
const IGNORED = `${VOLATILE_NAMES.join(", ")} and MIME boundaries`;

// The comparison of the same two mails, which the tab draws again, such as when the records are
// checked: its sections, computed again only if their texts change, the sections that the user
// opened or closed, by title, and the unchanged lines that the user showed, by their first line.
let shown = newShown(null);

function newShown(pair) {
  return { pair, sections: new Map(), toggled: new Map(), expanded: new Set() };
}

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
      "Only messages that a test sent, or that a test class sent outside its tests, can be" +
        " compared with other runs.",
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
  return [
    toolbar(counterparts.runs, run, diff.otherId, ignoreVolatile, handlers),
    comparison(message, run, diff, ignoreVolatile),
  ];
}

function toolbar(runs, run, otherId, ignoreVolatile, handlers) {
  const runSelect = h(
    "select",
    {
      id: "diff-run",
      dataset: { focus: "compare-run" },
      onChange: () => handlers.onCompareRun(runSelect.value),
    },
    runGroup(
      "Earlier runs",
      runs.filter((found) => found.earlier),
    ),
    // Closest first, like the earlier runs.
    runGroup("Later runs", runs.filter((found) => !found.earlier).reverse()),
  );
  runSelect.value = run?.id ?? "";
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
    h(
      "span",
      { className: "diff-field" },
      h("label", { for: "diff-run", text: "Compare with" }),
      runSelect,
    ),
    messageField(run?.messages ?? [], otherId, handlers),
    h(
      "label",
      { className: "diff-option", title: `Leaves out ${IGNORED}, which differ in every message.` },
      ignore,
      h("span", { text: "Ignore headers that change every time" }),
    ),
  );
}

// Left out when the test sent one email in the run, as then there is nothing to choose.
function messageField(messages, otherId, handlers) {
  if (messages.length < 2) {
    return null;
  }
  const messageSelect = h(
    "select",
    {
      id: "diff-message",
      dataset: { focus: "compare-message" },
      onChange: () => handlers.onCompareMessage(messageSelect.value),
    },
    messages.map((found, index) => {
      const subject = found.subject ?? "(no subject)";
      return h("option", {
        value: found.id,
        text: `${index + 1}. ${subject} \u2192 ${formatRecipients(found.to)}`,
      });
    }),
  );
  messageSelect.value = otherId ?? "";
  return h(
    "span",
    { className: "diff-field" },
    h("label", { for: "diff-message", text: "Message" }),
    messageSelect,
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
  const all = sections(other.message, message, ignoreVolatile);
  const changed = all.filter(isChanged);
  const otherRun = run == null ? "the other run" : `the run of ${formatDateTime(run.startedAt)}`;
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
          `The message of ${otherRun}`,
        ),
        h(
          "span",
          { className: "diff-legend-item added" },
          h("span", { className: "diff-sign", text: "+" }),
          `This message, of the run of ${formatDateTime(message.run.startedAt)}`,
        ),
      ),
    ),
    all.map(sectionView),
  );
}

// "before" is the other mail, so that the lines of this one are the added ones.
function sections(before, after, ignoreVolatile) {
  const pair = JSON.stringify([after.id, before.id]);
  if (shown.pair !== pair) {
    shown = newShown(pair);
  }
  return [
    section("Summary", summary(before), summary(after), "a summary"),
    section("Text", before.textBody, after.textBody, "a text body"),
    section("HTML Source", before.htmlSource, after.htmlSource, "an HTML body", htmlLines),
    section("Attachments", attachments(before), attachments(after), "attachments"),
    section("Headers", headers(before, ignoreVolatile), headers(after, ignoreVolatile), "headers"),
  ];
}

// The same lines are kept while the texts stay the same, so that the lines shown stay shown.
// toLines makes the lines to compare of each text.
function section(title, before, after, what, toLines = (text) => text) {
  const found = shown.sections.get(title);
  if (found != null && found.before === before && found.after === after) {
    return found;
  }
  const computed = { ...compare(title, before, after, what, toLines), before, after };
  shown.sections.set(title, computed);
  return computed;
}

function compare(title, before, after, what, toLines) {
  if (before == null && after == null) {
    return { title, lines: null, added: 0, removed: 0, note: `Neither message has ${what}.` };
  }
  const lines = diffLines(toLines(before) ?? "", toLines(after) ?? "");
  const counts = countChanges(lines);
  // All the lines are the same, but the texts break lines in other places. This happens when the
  // lines of the HTML source break between tags where one of the texts had no line break.
  const breaksOnly =
    before != null &&
    after != null &&
    counts.added + counts.removed === 0 &&
    splitLines(before).join("\n") !== splitLines(after).join("\n");
  const note =
    before == null
      ? `Only this message has ${what}.`
      : after == null
        ? `Only the other message has ${what}.`
        : breaksOnly
          ? "Only the line breaks between tags differ, which the lines do not show: they break" +
            " between all tags. Between inline elements, such as links, a line break shows as" +
            " a space."
          : null;
  return { title, lines, note, breaksOnly, ...counts };
}

function isChanged(section) {
  return section.added + section.removed > 0 || section.breaksOnly === true;
}

// Who the mail was delivered to tells also the Bcc addresses, which the mail that GreenMail
// receives does not have.
function summary(message) {
  return [
    `Subject: ${message.subject ?? "(no subject)"}`,
    `From: ${message.from ?? "(unknown)"}`,
    `To: ${formatRecipients(message.to)}`,
    `Cc: ${formatRecipients(message.cc)}`,
    `Bcc: ${formatRecipients(message.bcc)}`,
    `Reply-To: ${formatRecipients(message.replyTo)}`,
    `Delivered to: ${formatRecipients(message.deliveredTo)}`,
  ].join("\n");
}

// One tag per line where tags follow each other, so that HTML written on one line is not one
// changed line.
function htmlLines(html) {
  return html == null ? null : html.replace(/></g, ">\n<");
}

// The exact size and the start of the SHA-256 of the content, so that a change of one byte, or of
// the content alone, is a changed line. Then how many images of the HTML body were found, as an
// image is no longer shown when its Content-ID changes. Not the Content-IDs, which some libraries
// make up anew for each mail.
function attachments(message) {
  const lines = message.attachments.map(attachmentLine);
  const images = message.cidImages;
  const missing = images.missingContentIds.length;
  const notShown = images.notShownImages.length;
  if (images.resolvedCount + missing + notShown > 0) {
    lines.push(
      `HTML inline images: ${images.resolvedCount} resolved, ${missing} missing, ` +
        `${notShown} not shown`,
    );
  }
  return lines.length === 0 ? null : lines.join("\n");
}

function attachmentLine(attachment) {
  return [
    attachment.fileName ?? "(unnamed)",
    attachment.contentType.split(";")[0].trim(),
    exactSize(attachment.size),
    attachment.decodeError != null
      ? "could not be decoded"
      : `SHA-256 ${attachment.sha256.slice(0, HASH_LENGTH)}`,
    attachment.inlineImage ? "inline image" : null,
  ]
    .filter((part) => part != null)
    .join(" \u00b7 ");
}

function exactSize(size) {
  if (size == null) {
    return "unknown size";
  }
  return size === 1 ? "1 byte" : `${BYTES.format(size)} bytes`;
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
  const changed = isChanged(section);
  const toggled = shown.toggled;
  const details = h(
    "details",
    {
      className: changed ? "diff-section changed" : "diff-section",
      open: toggled.get(section.title) ?? changed,
      // Browsers also report that a section was drawn open, which is not the user's choice.
      onToggle: () => {
        if (details.open !== (toggled.get(section.title) ?? changed)) {
          toggled.set(section.title, details.open);
        }
      },
    },
    h(
      "summary",
      { dataset: { focus: `section:${section.title}` } },
      h("span", { className: "diff-section-title", text: section.title }),
      changeCount(section),
    ),
    section.note != null ? h("p", { className: "diff-note", text: section.note }) : null,
    section.lines != null && section.lines.length > 0 ? linesView(section) : null,
  );
  return details;
}

function changeCount(section) {
  if (section.lines == null) {
    return h("span", { className: "diff-count", text: "None" });
  }
  if (section.breaksOnly) {
    return h("span", { className: "diff-count", text: "Line breaks only" });
  }
  if (section.added + section.removed === 0) {
    return h("span", { className: "diff-count", text: "No changes" });
  }
  return h(
    "span",
    { className: "diff-count" },
    section.added > 0
      ? h("span", { className: "diff-count-added", text: `+${section.added}` })
      : null,
    section.removed > 0
      ? h("span", { className: "diff-count-removed", text: `\u2212${section.removed}` })
      : null,
  );
}

function linesView(section) {
  const expanded = shown.expanded;
  return h(
    "div",
    { className: "diff-lines" },
    collapse(section.lines, CONTEXT_LINES).map((item) => {
      if (item.kind !== "skipped") {
        return lineView(item);
      }
      return expanded.has(item.lines[0])
        ? shownLines(section.title, item.lines)
        : skipped(section.title, item.lines, expanded);
    }),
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

// Unchanged lines that the user showed. The first one takes the focus from the button that showed
// them, which is gone, and gets it back when the tab is drawn again.
function shownLines(title, lines) {
  const views = lines.map(lineView);
  views[0].setAttribute("tabindex", "-1");
  views[0].dataset.focus = `lines:${title}:${lines[0].after}`;
  return views;
}

function skipped(title, lines, expanded) {
  const button = h("button", {
    type: "button",
    className: "diff-skipped",
    dataset: { focus: `skipped:${title}:${lines[0].after}` },
    text: lines.length === 1 ? "Show 1 unchanged line" : `Show ${lines.length} unchanged lines`,
    onClick: () => {
      expanded.add(lines[0]);
      const views = shownLines(title, lines);
      // In a fragment, as spreading the lines into the call fails for very many.
      const fragment = document.createDocumentFragment();
      append(fragment, views);
      button.replaceWith(fragment);
      views[0].focus();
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
