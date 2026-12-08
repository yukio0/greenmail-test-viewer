// Starts the UI: holds the state, loads the data from the API and redraws each pane when its data
// changes. The records are checked every few seconds, and the selection is kept in the hash of the
// URL.
import { ApiError, UnreachableError, api } from "./api.js";
import { availableTab, renderDetail, renderDetailMeta, renderDiffTab } from "./detail.js";
import { h, replace } from "./dom.js";
import { formatDateTime, toErrorMessage } from "./format.js";
import { focusCard, renderList, scrollToNew } from "./list.js";
import { setUpPaneResizers } from "./panes.js";
import {
  ALL,
  failureCount,
  findNode,
  findSelection,
  findTest,
  renderTree,
  testResults,
} from "./tree.js";

// The viewer checks the files twice a second, so new emails appear within about a second.
const POLL_INTERVAL_MS = 1000;
const TITLE = document.title;
const SEARCH_DELAY_MS = 250;
const ORDER_STORAGE_KEY = "greenmail-test-viewer.list-order";
// Small enough to draw at once, even when a list has thousands of mails.
const LIST_PAGE_SIZE = 200;

const state = {
  // The revision restarts with the viewer, so both are compared.
  instance: null,
  revision: null,
  directories: [],
  problems: { count: 0, messages: [] },
  problemsOpen: false,
  runInfoOpen: false,
  runs: null,
  run: "",
  tree: null,
  selection: ALL,
  pendingNode: null,
  // The test from a link that the extension logs, looked up at each refresh until it is found, and
  // the name of the run in which it failed.
  pendingTest: null,
  pendingTestRun: null,
  awaitingTree: false,
  revealNode: false,
  collapsed: new Set(),
  failedOnly: false,
  query: "",
  messages: [],
  total: 0,
  // How many mails the list asks for: one page, and one more for each "Show more". Never more, so
  // that the list stays fast however many mails arrive.
  listLimit: LIST_PAGE_SIZE,
  newestCapturedAt: null,
  newestFirst: loadNewestFirst(),
  newIds: new Set(),
  listContext: null,
  messageId: null,
  // The selected mail if the last list has it, even beyond the mails that it shows.
  listedSelection: null,
  revealMessage: false,
  checkSelection: false,
  detail: { status: "none" },
  preferredTab: "html",
  tab: "html",
  previewMode: "desktop",
  moreDetails: false,
  // The Diff tab: the mails of other runs that the selected mail can be compared with, and the
  // chosen one.
  diff: noDiff(null),
  // The mail to compare with from the URL, chosen once the mails to compare with are loaded.
  pendingCompare: null,
  ignoreVolatile: true,
};

const elements = {
  runSelect: byId("run-select"),
  liveUpdate: byId("live-update"),
  liveUpdateText: byId("live-update-text"),
  errorBanner: byId("error-banner"),
  problemsButton: byId("problems-button"),
  problemsPanel: byId("problems-panel"),
  sidePanels: byId("side-panels"),
  runInfoButton: byId("run-info-button"),
  runInfoPanel: byId("run-info-panel"),
  layout: byId("layout"),
  failedOnly: byId("failed-only"),
  failedCount: byId("failed-count"),
  tree: byId("tree"),
  listTitle: byId("list-title"),
  listCount: byId("list-count"),
  listNew: byId("list-new"),
  listOrder: byId("list-order"),
  search: byId("search"),
  list: byId("list"),
  listStatus: byId("list-status"),
  detail: byId("detail"),
};

const drawn = {
  runs: "",
  tree: "",
  messages: "",
  problems: "",
  runInfo: "",
  searched: "",
  node: "",
};
// Responses to requests that newer ones replaced are dropped. The mails to compare with (diff) and
// the chosen one (compared) are asked for apart, so that a choice does not drop the lists that a
// new run updates.
const requests = { refresh: 0, messages: 0, detail: 0, diff: 0, compared: 0 };
// How many times the records were checked for the selected mail. The mails to compare it with that
// were asked for before the last check may be out of date.
let recordChecks = 0;
let listError = null;
// The list that could not be loaded, which the next check of the records loads again.
let failedList = null;
// The page that "Show more" asked for, until a list with it is shown.
let morePending = null;

function byId(id) {
  const element = document.getElementById(id);
  if (element == null) {
    throw new Error(`Missing element #${id}`);
  }
  return element;
}

// Loads the runs, the tree and the list, and checks the selected mail. Returns false if a newer
// refresh started, which renders instead.
async function refresh() {
  const request = ++requests.refresh;
  requests.messages++;
  try {
    return await refreshFor(request);
  } catch (error) {
    if (request !== requests.refresh) {
      return false;
    }
    state.revision = null;
    throw error;
  }
}

async function refreshFor(request) {
  const [runs, latest] = await Promise.all([api.runs(), loadTree(state.run)]);
  if (request !== requests.refresh) {
    return false;
  }
  let shown = latest;
  hideError();
  if (shown.run !== state.run) {
    state.run = shown.run;
    showError("The selected run is no longer available. The latest result of each test is shown.");
    saveUrl(false);
  }
  state.runs = runs;
  const linkedRun = runOfLink(shown.tree);
  if (linkedRun != null) {
    shown = await loadTree(linkedRun);
    if (request !== requests.refresh) {
      return false;
    }
    state.run = shown.run;
  }
  state.tree = shown.tree;
  resolveSelection();
  drawRuns();
  drawRunInfo();
  drawTree();
  await loadListAndDetail({ list: true, detail: () => true });
  if (request !== requests.refresh) {
    return false;
  }
  keepSelectionInList();
  return true;
}

async function loadTree(run) {
  try {
    return { run, tree: await api.tree(run) };
  } catch (error) {
    if (error instanceof ApiError && error.status === 404 && run !== "") {
      return { run: "", tree: await api.tree("") };
    }
    throw error;
  }
}

// The link to a failed test names the run in which it failed. That run is shown on its own when the
// latest result of the test is from another run, such as after the tests ran again. Until the run
// is read, and once it is no longer kept, the latest result is shown.
function runOfLink(tree) {
  const name = state.pendingTestRun;
  if (state.pendingTest == null || name == null || state.run !== "") {
    return null;
  }
  for (const result of testResults(tree, state.pendingTest)) {
    const module = (state.runs?.modules ?? []).find((found) => found.id === result.source);
    const run = module?.runs.find((found) => found.name === name);
    if (run != null) {
      state.pendingTestRun = null;
      return run.id === result.runId ? null : run.id;
    }
  }
  return null;
}

function resolveSelection() {
  state.awaitingTree = false;
  if (state.pendingTest != null) {
    const test = findTest(state.tree, state.pendingTest);
    if (test == null) {
      return;
    }
    state.selection = test;
    state.pendingTest = null;
    state.pendingTestRun = null;
    state.pendingNode = null;
    state.revealNode = true;
    saveUrl(false);
    return;
  }
  // A selection that a refresh no longer finds is kept, such as while a module is cleaned and
  // tested again. One from the URL or from before another run was chosen falls back to all
  // messages.
  const key = state.pendingNode ?? state.selection.key;
  const found = findSelection(state.tree, key);
  if (found != null) {
    state.selection = found;
  } else if (state.pendingNode != null) {
    state.selection = ALL;
    state.pendingNode = null;
    saveUrl(false);
  }
  state.pendingNode = null;
}

async function loadMessages() {
  const request = ++requests.messages;
  const selection = state.selection;
  const context = currentListContext();
  const sameList = context === state.listContext;
  const selected = state.messageId;
  let limit = sameList ? state.listLimit : LIST_PAGE_SIZE;
  for (const asked of [failedList, morePending]) {
    if (asked != null && asked.context === context) {
      limit = Math.max(limit, asked.limit);
    }
  }
  let answer;
  try {
    answer = await api.messages({
      source: selection.source,
      class: selection.class,
      test: selection.test,
      group: selection.group,
      run: state.run,
      q: state.query,
      order: state.newestFirst ? "newest" : "oldest",
      limit: String(limit),
      selected,
    });
  } catch (error) {
    if (request !== requests.messages) {
      return false;
    }
    failedList = { context, limit };
    listError = error;
    throw error;
  }
  if (request !== requests.messages) {
    return false;
  }
  failedList = null;
  listError = null;
  hideError("list");
  if (!sameList) {
    state.newIds.clear();
    state.listContext = context;
    state.checkSelection = true;
  } else {
    const known = new Set(state.messages.map((message) => message.id));
    const newest = capturedTime({ capturedAt: state.newestCapturedAt });
    for (const message of answer.messages) {
      if (!known.has(message.id) && capturedTime(message) > newest) {
        state.newIds.add(message.id);
      }
    }
  }
  state.messages = answer.messages;
  state.total = answer.total;
  state.listLimit = limit;
  state.listedSelection = answer.selectedInList === true ? selected : null;
  state.newestCapturedAt = answer.newestCapturedAt ?? null;
  drawList();
  keepSelectionInList();
  const more = morePending;
  morePending = null;
  if (more != null && more.context === context) {
    more.shown();
  }
  return true;
}

async function loadListAndDetail(asked) {
  let listFailure = null;
  if (asked.list) {
    try {
      await loadMessages();
    } catch (error) {
      listFailure = error;
    }
  }
  if (asked.detail()) {
    await checkDetail();
  }
  if (listFailure != null && listFailure === listError) {
    throw listFailure;
  }
}

function currentListContext() {
  return JSON.stringify([state.run, state.selection.key, state.query, state.newestFirst]);
}

function capturedTime(message) {
  const time = Date.parse(message.capturedAt ?? "");
  return Number.isNaN(time) ? -Infinity : time;
}

async function showMore() {
  if (currentListContext() !== state.listContext) {
    return;
  }
  const last = state.messages[state.messages.length - 1]?.id;
  const shown = state.messages.length;
  morePending = {
    context: state.listContext,
    limit: state.listLimit + LIST_PAGE_SIZE,
    shown: () => {
      const focused = document.activeElement;
      if (focused == null || focused === document.body || elements.list.contains(focused)) {
        const index = state.messages.findIndex((message) => message.id === last);
        focusCard(elements.list, index >= 0 ? index + 1 : shown);
      }
      elements.listStatus.textContent = `Showing ${state.messages.length} of ${state.total}`;
    },
  };
  await loadMessages();
}

// Selects another mail, or none. The answers about the mails to compare the previous one with are
// dropped, as they would take the comparison that the URL asks for the new one. The previous mail
// asks for them again if it is shown again.
function setMessageId(id) {
  if (id === state.messageId) {
    return;
  }
  state.messageId = id;
  requests.diff++;
  requests.compared++;
  state.diff = { ...state.diff, checks: null };
}

async function selectMessage(id, push) {
  setMessageId(id);
  state.pendingCompare = null;
  state.newIds.delete(id);
  saveUrl(push);
  drawList(true);
  const request = ++requests.detail;
  state.detail = { status: "loading" };
  drawDetail();
  const detail = await loadDetail(id);
  if (request === requests.detail) {
    showDetail(detail);
    await loadDiff();
  }
}

function clearMessage() {
  setMessageId(null);
  requests.detail++;
  state.detail = { status: "none" };
  saveUrl(false);
  drawList(true);
  drawDetail();
}

// Stops showing the selected mail if the list does not have it. Checked once the list changes or
// Back and Forward choose the mail, after the requested list and tree arrive.
function keepSelectionInList() {
  if (
    !state.checkSelection ||
    state.detail.status === "loading" ||
    state.awaitingTree ||
    state.listContext !== currentListContext()
  ) {
    return;
  }
  state.checkSelection = false;
  const listed =
    state.listedSelection === state.messageId ||
    state.messages.some((message) => message.id === state.messageId);
  if (state.messageId != null && !listed && state.detail.status !== "gone") {
    clearMessage();
  }
}

// A mail that cannot be loaded for now (unreachable or 503) is marked to be loaded again later
// (retry).
async function loadDetail(id) {
  try {
    return { status: "loaded", message: await api.message(id) };
  } catch (error) {
    if (error instanceof ApiError && error.status === 404) {
      return { status: "gone" };
    }
    return { status: "error", error: toErrorMessage(error), retry: canRetry(error) };
  }
}

function canRetry(error) {
  return error instanceof UnreachableError || (error instanceof ApiError && error.status === 503);
}

function showDetail(detail) {
  state.detail = detail;
  if (detail.status === "loaded") {
    state.tab = availableTab(detail.message, state.preferredTab);
    // A link to a comparison that the mail no longer has shows the mail.
    if (state.tab !== "diff" && state.pendingCompare != null) {
      state.pendingCompare = null;
      saveUrl(false);
    }
  }
  drawDetail();
  keepSelectionInList();
}

// Checks the selected mail again, and loads the mails to compare it with, which a new run may add
// to.
async function checkDetail() {
  recordChecks++;
  await checkMessage();
  await loadDiff(true);
}

// A mail that is shown is loaded again only if its file was replaced, as loading a large one takes
// long. Otherwise only what the records tell about it is, such as the result of its test, which is
// written after its mails. A mail that cannot be checked is loaded again, which tells why.
async function checkMessage() {
  const id = state.messageId;
  if (id == null) {
    return;
  }
  const request = ++requests.detail;
  if (state.detail.status === "loaded") {
    const record = await loadRecord(id);
    if (request !== requests.detail) {
      return;
    }
    if (record != null && record.fileVersion === state.detail.message.fileVersion) {
      const message = { ...state.detail.message, ...record };
      if (JSON.stringify(message) !== JSON.stringify(state.detail.message)) {
        state.detail = { ...state.detail, message };
        renderDetailMeta(elements.detail, message, detailView(), detailHandlers);
      }
      return;
    }
  }
  const detail = await loadDetail(id);
  if (request !== requests.detail) {
    return;
  }
  if (detail.status === "loaded" && state.detail.status === "loaded") {
    if (mailContent(detail.message) !== mailContent(state.detail.message)) {
      showDetail(detail);
    } else if (JSON.stringify(detail.message) !== JSON.stringify(state.detail.message)) {
      state.detail = detail;
      renderDetailMeta(elements.detail, detail.message, detailView(), detailHandlers);
    }
    return;
  }
  if (JSON.stringify(detail) === JSON.stringify(state.detail)) {
    return;
  }
  showDetail(detail);
}

async function loadRecord(id) {
  try {
    return await api.messageRecord(id);
  } catch {
    return null;
  }
}

function noDiff(messageId) {
  return {
    messageId,
    status: "none",
    // The value of recordChecks when the mails to compare with were asked for, or null if they are
    // to be asked for again.
    checks: null,
    counterparts: null,
    error: null,
    retry: false,
    runId: null,
    otherId: null,
    other: { status: "none" },
  };
}

// Loads the mails that the selected mail can be compared with while the Diff tab is shown, and the
// chosen one. They are loaded again when forced, such as when the records change, and when the tab
// is shown after they could not be loaded, after the records were checked while another tab was
// shown, or after another mail was selected.
async function loadDiff(force = false) {
  const id = state.messageId;
  if (id == null || state.tab !== "diff" || state.detail.status !== "loaded") {
    return;
  }
  const sameMessage = state.diff.messageId === id;
  const current =
    sameMessage &&
    (state.diff.status === "loading" || state.diff.status === "loaded") &&
    state.diff.checks === recordChecks;
  if (current && !force) {
    return;
  }
  const request = ++requests.diff;
  const checks = recordChecks;
  if (!sameMessage) {
    state.diff = { ...noDiff(id), status: "loading", checks };
    drawDiff();
  }
  let counterparts;
  try {
    counterparts = await api.counterparts(id);
  } catch (error) {
    if (request !== requests.diff) {
      return;
    }
    // A deleted mail shows as gone in its detail. A comparison already shown stays until the viewer
    // can be reached again, when the poll asks again for the mails to compare with.
    if (
      (error instanceof ApiError && error.status === 404) ||
      (state.diff.status === "loaded" && canRetry(error))
    ) {
      return;
    }
    state.diff = {
      ...noDiff(id),
      status: "error",
      error: toErrorMessage(error),
      retry: canRetry(error),
    };
    drawDiff();
    return;
  }
  if (request !== requests.diff) {
    return;
  }
  const previous = state.diff;
  const [runId, otherId] = chooseCompared(counterparts, previous);
  // A mail never changes, so one that was loaded is kept.
  const keepOther =
    otherId === previous.otherId &&
    (previous.other.status === "loaded" || previous.other.status === "gone");
  state.diff = {
    messageId: id,
    status: "loaded",
    checks,
    counterparts,
    error: null,
    retry: false,
    runId,
    otherId,
    other: keepOther ? previous.other : { status: otherId == null ? "none" : "loading" },
  };
  saveUrl(false);
  const unchanged =
    keepOther &&
    previous.status === "loaded" &&
    previous.runId === runId &&
    JSON.stringify([previous.counterparts.runs, previous.counterparts.comparable]) ===
      JSON.stringify([counterparts.runs, counterparts.comparable]);
  if (!unchanged) {
    drawDiff();
  }
  if (!keepOther && otherId != null) {
    await loadCompared(otherId, ++requests.compared);
  }
}

// The mail from the URL, else the one chosen before, else the one that the viewer suggests.
function chooseCompared(counterparts, previous) {
  const runOf = (messageId) =>
    counterparts.runs.find((run) => run.messages.some((message) => message.id === messageId));
  const pending = state.pendingCompare;
  state.pendingCompare = null;
  for (const messageId of [pending, previous.otherId]) {
    const run = messageId == null ? null : runOf(messageId);
    if (run != null) {
      return [run.id, messageId];
    }
  }
  const run =
    counterparts.runs.find((found) => found.id === counterparts.suggestedRun) ??
    counterparts.runs[0];
  return run == null ? [null, null] : [run.id, run.suggested];
}

// The mails to compare with that are being asked for keep the choice, which replaces the one that
// the URL asked for.
async function selectCompared(runId, otherId) {
  const request = ++requests.compared;
  state.pendingCompare = null;
  state.diff = { ...state.diff, runId, otherId, other: { status: "loading" } };
  saveUrl(false);
  drawDiff();
  await loadCompared(otherId, request);
}

async function loadCompared(id, request) {
  const other = await loadDetail(id);
  if (request !== requests.compared || state.diff.otherId !== id) {
    return;
  }
  state.diff = { ...state.diff, other };
  drawDiff();
}

function drawDiff() {
  if (state.detail.status !== "loaded" || state.tab !== "diff") {
    return;
  }
  if (!renderDiffTab(elements.detail, state.detail.message, detailView(), detailHandlers)) {
    drawDetail();
  }
}

// The content of the mail, to detect whether it changed; not its metadata, such as the result of
// its test.
function mailContent(message) {
  return JSON.stringify([
    message.headers,
    message.textBody,
    message.htmlBody,
    message.htmlSource,
    message.attachments,
    message.source,
    message.partTree,
  ]);
}

function applyUrl() {
  const params = new URLSearchParams(location.hash.slice(1));
  state.run = params.get("run") ?? "";
  state.pendingNode = params.get("node") ?? ALL.key;
  state.pendingTest = params.get("test");
  state.pendingTestRun = params.get("runName");
  state.awaitingTree = true;
  state.failedOnly = params.get("failed") === "1";
  // A link to a comparison opens the Diff tab.
  state.pendingCompare = params.get("compare");
  if (state.pendingCompare != null) {
    state.preferredTab = "diff";
  }
  const messageId = params.get("message");
  if (messageId !== state.messageId) {
    setMessageId(messageId);
    state.revealMessage = true;
    state.checkSelection = true;
    requests.detail++;
    state.detail = { status: messageId == null ? "none" : "loading" };
    drawDetail();
  } else if (
    state.pendingCompare != null &&
    state.detail.status === "loaded" &&
    state.tab !== "diff"
  ) {
    // A link to a comparison of the mail already shown opens its Diff tab as well, and the check of
    // the records that follows chooses the comparison. A mail without the tab is only shown.
    showDetail(state.detail);
  }
}

function saveUrl(push) {
  const params = new URLSearchParams();
  if (state.run !== "") {
    params.set("run", state.run);
  }
  const node = state.pendingNode ?? state.selection.key;
  if (state.pendingTest != null) {
    params.set("test", state.pendingTest);
    if (state.pendingTestRun != null) {
      params.set("runName", state.pendingTestRun);
    }
  } else if (node !== ALL.key) {
    params.set("node", node);
  }
  if (state.messageId != null) {
    params.set("message", state.messageId);
  }
  const compare =
    state.pendingCompare ??
    (state.tab === "diff" && state.diff.messageId === state.messageId ? state.diff.otherId : null);
  if (state.messageId != null && compare != null) {
    params.set("compare", compare);
  }
  if (state.failedOnly) {
    params.set("failed", "1");
  }
  const hash = params.toString();
  if (hash === location.hash.slice(1)) {
    return;
  }
  const url = hash === "" ? location.pathname + location.search : `#${hash}`;
  if (push) {
    history.pushState(null, "", url);
  } else {
    history.replaceState(null, "", url);
  }
}

function drawRuns() {
  const json = JSON.stringify([state.runs, state.run]);
  if (json === drawn.runs) {
    return;
  }
  drawn.runs = json;
  const modules = state.runs?.modules ?? [];
  const options = [h("option", { value: "", text: "Latest per test" })];
  for (const module of modules) {
    const runs = module.runs.map((run) =>
      h("option", {
        value: run.id,
        text: [
          `${formatDateTime(run.startedAt)}${run.finished ? "" : " (not finished)"}`,
          run.mailCount === 1 ? "1 message" : `${run.mailCount} messages`,
          run.failureCount > 0 ? `${run.failureCount} failed` : null,
        ]
          .filter((part) => part != null)
          .join(" \u00b7 "),
      }),
    );
    if (modules.length > 1) {
      options.push(h("optgroup", { label: module.name }, runs));
    } else {
      options.push(...runs);
    }
  }
  replace(elements.runSelect, options);
  elements.runSelect.value = state.run;
}

const treeHandlers = {
  onSelect: (selection) => {
    state.selection = selection;
    state.pendingNode = null;
    state.pendingTest = null;
    state.pendingTestRun = null;
    saveUrl(true);
    drawTree();
    elements.list.scrollTop = 0;
    loadMessages().catch(showFailure);
  },
  onToggle: (key) => {
    if (state.collapsed.has(key)) {
      state.collapsed.delete(key);
    } else {
      state.collapsed.add(key);
    }
    drawTree();
  },
};

function drawTree() {
  const failures = failureCount(state.tree);
  elements.failedCount.textContent = String(failures);
  // Failures show in the browser tab too.
  document.title = failures > 0 ? `${failures} failed \u00b7 ${TITLE}` : TITLE;
  elements.failedOnly.setAttribute("aria-pressed", String(state.failedOnly));
  // Stays enabled while pressed, so that the filter can be turned off when the failures are gone.
  // aria-disabled, as a button that becomes disabled loses the focus.
  elements.failedOnly.setAttribute("aria-disabled", String(failures === 0 && !state.failedOnly));
  const json = JSON.stringify([
    state.tree?.modules,
    state.selection.key,
    [...state.collapsed],
    state.failedOnly,
  ]);
  if (json === drawn.tree) {
    return;
  }
  drawn.tree = json;
  renderTree(
    elements.tree,
    state.tree,
    {
      selectionKey: state.selection.key,
      collapsed: state.collapsed,
      failedOnly: state.failedOnly,
    },
    treeHandlers,
  );
  if (state.revealNode) {
    state.revealNode = false;
    elements.tree
      .querySelector('[role="treeitem"][aria-selected="true"]')
      ?.scrollIntoView({ block: "nearest" });
  }
  // The test or class shown is drawn again only if it changed, so that the text selected in it
  // stays.
  if (state.detail.status === "none" && shownWithoutMail(detailView()) !== drawn.node) {
    drawDetail();
  }
}

const listHandlers = {
  onSelect: (id, byKeyboard) => selectMessage(id, !byKeyboard).catch(showFailure),
  onMore: () => {
    showMore().catch(showFailure);
  },
};

function drawList(force = false) {
  elements.listTitle.textContent = state.selection.title;
  elements.listCount.textContent = String(state.total);
  elements.listOrder.textContent = state.newestFirst ? "Newest first" : "Oldest first";
  const messages = state.messages;
  const newIds = messages
    .filter((message) => state.newIds.has(message.id))
    .map((message) => message.id);
  elements.listNew.textContent = `${newIds.length} new`;
  // The button goes with the last of its mails, such as when their records are deleted, and the
  // focus then moves to the next button.
  if (newIds.length === 0 && document.activeElement === elements.listNew) {
    elements.listOrder.focus();
  }
  elements.listNew.hidden = newIds.length === 0;
  const searched = searchedFolders();
  const json = JSON.stringify([
    messages,
    state.total,
    state.messageId,
    state.query,
    searched,
    newIds,
    new Date().toDateString(),
  ]);
  if (json === drawn.messages && !force) {
    return;
  }
  drawn.messages = json;
  renderList(
    elements.list,
    messages,
    {
      messageId: state.messageId,
      query: state.query,
      reveal: state.revealMessage,
      searched,
      newIds: new Set(newIds),
      total: state.total,
      more: Math.min(LIST_PAGE_SIZE, state.total - messages.length),
    },
    listHandlers,
  );
  state.revealMessage = false;
}

const detailHandlers = {
  onTab: (tab) => {
    state.preferredTab = tab;
    state.tab = tab;
    state.pendingCompare = null;
    drawDetail();
    saveUrl(false);
    loadDiff().catch(showFailure);
  },
  onCompareRun: (runId) => {
    const run = state.diff.counterparts?.runs.find((found) => found.id === runId);
    if (run != null) {
      selectCompared(run.id, run.suggested).catch(showFailure);
    }
  },
  onCompareMessage: (messageId) => {
    selectCompared(state.diff.runId, messageId).catch(showFailure);
  },
  onIgnoreVolatile: (ignore) => {
    state.ignoreVolatile = ignore;
    drawDiff();
  },
  onPreviewMode: (mode) => {
    state.previewMode = mode;
  },
  onMoreDetails: (open) => {
    state.moreDetails = open;
  },
  onSelectTest: (uniqueId) => {
    const selection = findSelection(state.tree, `t:${state.selection.source}:${uniqueId}`);
    if (selection == null) {
      return;
    }
    state.collapsed.delete(state.selection.key);
    state.revealNode = true;
    treeHandlers.onSelect(selection);
  },
};

function searchedFolders() {
  return state.tree != null && state.tree.modules.length === 0
    ? { directories: state.directories, problems: state.problems.count }
    : null;
}

function detailView() {
  const none = state.detail.status === "none";
  return {
    tab: state.tab,
    previewMode: state.previewMode,
    moreDetails: state.moreDetails,
    diff: state.diff,
    ignoreVolatile: state.ignoreVolatile,
    node: none ? findNode(state.tree, state.selection) : null,
    searched: none ? searchedFolders() : null,
  };
}

function drawDetail() {
  const view = detailView();
  elements.layout.classList.toggle(
    "has-detail",
    state.detail.status !== "none" || view.node != null || view.searched != null,
  );
  drawn.searched = JSON.stringify(view.searched);
  drawn.node = shownWithoutMail(view);
  renderDetail(elements.detail, state.detail, view, detailHandlers);
}

// What the detail shows when no mail is selected, to tell whether it changed.
function shownWithoutMail(view) {
  return JSON.stringify([view.node, view.searched]);
}

// Storage may be blocked, and the order is then not kept.
function loadNewestFirst() {
  try {
    return localStorage.getItem(ORDER_STORAGE_KEY) !== "oldest";
  } catch {
    return true;
  }
}

function saveNewestFirst(newestFirst) {
  try {
    localStorage.setItem(ORDER_STORAGE_KEY, newestFirst ? "newest" : "oldest");
  } catch {}
}

function drawProblems() {
  const { count, messages } = state.problems;
  const open = state.problemsOpen && count > 0;
  const active = document.activeElement;
  const focused = elements.problemsButton === active || elements.problemsPanel.contains(active);
  elements.problemsButton.hidden = count === 0;
  elements.problemsButton.textContent = count === 1 ? "1 read problem" : `${count} read problems`;
  elements.problemsButton.setAttribute("aria-expanded", String(open));
  elements.problemsPanel.hidden = !open;
  // The last problem was removed together with its button and panel, so the focus moves to the next
  // button.
  if (focused && count === 0) {
    elements.runInfoButton.focus();
  }
  const json = JSON.stringify(state.problems);
  if (json === drawn.problems) {
    return;
  }
  drawn.problems = json;
  replacePanel(
    elements.problemsPanel,
    panelHeader("Some records could not be read", PANELS.problems),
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
  const open = state.runInfoOpen;
  elements.runInfoButton.setAttribute("aria-expanded", String(open));
  elements.runInfoPanel.hidden = !open;
  const json = JSON.stringify([state.runs, state.run]);
  if (!open || json === drawn.runInfo) {
    return;
  }
  drawn.runInfo = json;
  const modules = state.runs?.modules ?? [];
  const shown = [];
  for (const module of modules) {
    const run =
      state.run === "" ? module.runs[0] : module.runs.find((found) => found.id === state.run);
    if (run != null) {
      shown.push(runInfo(module, run, modules.length > 1));
    }
  }
  replacePanel(
    elements.runInfoPanel,
    panelHeader(state.run === "" ? "Latest runs" : "Run", PANELS.runInfo),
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

function showError(message, source = "") {
  elements.errorBanner.textContent = message;
  elements.errorBanner.dataset.source = source;
  elements.errorBanner.hidden = false;
}

function hideError(source) {
  if (source == null || elements.errorBanner.dataset.source === source) {
    elements.errorBanner.hidden = true;
  }
}

function showFailure(error, source) {
  showError(
    `Could not load the data: ${toErrorMessage(error)}`,
    source ?? (error === listError ? "list" : ""),
  );
}

function setOnline(online) {
  const wasOffline = elements.liveUpdate.classList.contains("offline");
  elements.liveUpdate.classList.toggle("offline", !online);
  elements.liveUpdateText.textContent = online ? "Auto refresh" : "Offline, retrying";
  elements.liveUpdate.title = online
    ? "New records are shown automatically"
    : "The viewer cannot be reached. Retrying.";
  return wasOffline && online;
}

async function poll() {
  let checked = false;
  try {
    const status = await api.status();
    checked = true;
    const reconnected = setOnline(true);
    if (reconnected) {
      hideError();
    } else {
      // Clear the previous status error now that the status check has succeeded.
      hideError("status");
    }
    state.directories = status.directories ?? [];
    state.problems = status.problems ?? { count: 0, messages: [] };
    drawProblems();
    if (state.tree != null) {
      drawList();
      if (JSON.stringify(detailView().searched) !== drawn.searched) {
        drawDetail();
      }
    }
    if (status.instance !== state.instance || status.revision !== state.revision) {
      // Set only after a refresh that was rendered, so that a failed one is retried.
      if (await refresh()) {
        state.instance = status.instance;
        state.revision = status.revision;
      }
    } else {
      await loadListAndDetail({
        list: failedList != null,
        detail: () => state.detail.status === "error" && state.detail.retry === true,
      });
      // The mails to compare with are asked for again if they could not be loaded, or if they were
      // not loaded since the records were last checked.
      const diff = state.diff;
      if (
        (diff.status === "error" && diff.retry) ||
        (diff.other.status === "error" && diff.other.retry) ||
        (diff.status === "loaded" && diff.checks !== recordChecks)
      ) {
        await loadDiff(true);
      }
    }
  } catch (error) {
    if (error instanceof ApiError) {
      showFailure(error, checked ? undefined : "status");
    } else {
      setOnline(false);
    }
  } finally {
    setTimeout(poll, POLL_INTERVAL_MS);
  }
}

elements.runSelect.addEventListener("change", () => {
  state.run = elements.runSelect.value;
  // A run chosen while a link waits for its test is kept.
  state.pendingTestRun = null;
  state.pendingNode = state.selection.key;
  saveUrl(true);
  refresh().catch(showFailure);
});

const PANELS = {
  runInfo: {
    isOpen: () => state.runInfoOpen,
    setOpen: (open) => {
      state.runInfoOpen = open;
    },
    draw: drawRunInfo,
    button: elements.runInfoButton,
    element: elements.runInfoPanel,
  },
  problems: {
    isOpen: () => state.problemsOpen,
    setOpen: (open) => {
      state.problemsOpen = open;
    },
    draw: drawProblems,
    button: elements.problemsButton,
    element: elements.problemsPanel,
  },
};

// The page scrolls to an opened panel. A closed panel returns the focus to its button if the focus
// was inside it.
function setPanelOpen(panel, open, focusButton = false) {
  const active = document.activeElement;
  const focused = panel.element.contains(active) || panel.button === active;
  panel.setOpen(open);
  panel.draw();
  if (open) {
    const area = elements.sidePanels;
    area.scrollTop += panel.element.getBoundingClientRect().top - area.getBoundingClientRect().top;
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

for (const panel of Object.values(PANELS)) {
  panel.button.addEventListener("click", () => setPanelOpen(panel, !panel.isOpen()));
}

elements.failedOnly.addEventListener("click", () => {
  if (elements.failedOnly.getAttribute("aria-disabled") === "true") {
    return;
  }
  state.failedOnly = !state.failedOnly;
  saveUrl(false);
  drawTree();
});

elements.listOrder.addEventListener("click", () => {
  state.newestFirst = !state.newestFirst;
  saveNewestFirst(state.newestFirst);
  elements.listOrder.textContent = state.newestFirst ? "Newest first" : "Oldest first";
  elements.list.scrollTop = 0;
  loadMessages().catch(showFailure);
});

elements.listNew.addEventListener("click", () => scrollToNew(elements.list));

let searchTimer = 0;
elements.search.addEventListener("input", () => {
  clearTimeout(searchTimer);
  searchTimer = window.setTimeout(() => {
    state.query = elements.search.value.trim();
    loadMessages().catch(showFailure);
  }, SEARCH_DELAY_MS);
});

document.addEventListener("keydown", (event) => {
  const target = event.target;
  if (
    event.key !== "/" ||
    event.altKey ||
    event.ctrlKey ||
    event.metaKey ||
    target.isContentEditable ||
    ["INPUT", "TEXTAREA", "SELECT"].includes(target.tagName)
  ) {
    return;
  }
  event.preventDefault();
  elements.search.focus();
  elements.search.select();
});

document.addEventListener("keydown", (event) => {
  if (event.key !== "Escape" || event.target === elements.search) {
    return;
  }
  for (const panel of Object.values(PANELS)) {
    if (panel.isOpen()) {
      setPanelOpen(panel, false);
    }
  }
});

window.addEventListener("popstate", () => {
  applyUrl();
  refresh().catch(showFailure);
});

setUpPaneResizers(elements.layout);
applyUrl();
drawDetail();
poll();
