// The hash of the URL keeps what is shown, so that a reload, Back and Forward, and a link show it
// again: the run, the node of the tree or the test that a link names, the mail and the one that it
// is compared with, and whether only failed tests are shown. The defaults are left out.
import { ALL } from "./tree.js";

export function readUrl() {
  const params = new URLSearchParams(location.hash.slice(1));
  return {
    run: params.get("run") ?? "",
    node: params.get("node") ?? ALL.key,
    test: params.get("test"),
    runName: params.get("runName"),
    message: params.get("message"),
    compare: params.get("compare"),
    failedOnly: params.get("failed") === "1",
  };
}

// Adds an entry to the history if push is true, else replaces the current one.
export function writeUrl(shown, push) {
  const params = new URLSearchParams();
  if (shown.run !== "") {
    params.set("run", shown.run);
  }
  // A test from a link is kept until it is found, in place of the node.
  if (shown.test != null) {
    params.set("test", shown.test);
    if (shown.runName != null) {
      params.set("runName", shown.runName);
    }
  } else if (shown.node !== ALL.key) {
    params.set("node", shown.node);
  }
  if (shown.message != null) {
    params.set("message", shown.message);
    if (shown.compare != null) {
      params.set("compare", shown.compare);
    }
  }
  if (shown.failedOnly) {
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
