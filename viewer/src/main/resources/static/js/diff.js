// Compares two texts line by line, and the lines that changed word by word, with the algorithm of
// Myers (1986). Past a number of differences, the lines between the common start and end of the
// texts are shown as replaced instead, so that very different texts do not take long.

const MAX_LINE_COST = 1000;
const MAX_WORD_COST = 200;
// Below this share of unchanged characters, a changed line gets no word marks: they would mark
// nearly everything.
const MIN_SIMILARITY = 0.4;
// Above this many pairs of removed and added lines in one change, lines are paired by position.
const MAX_PAIRINGS = 400;
// Words of the scripts that separate words with spaces. Other characters, such as Japanese, count
// one by one.
const TOKEN = /[\p{Script=Latin}\p{Script=Greek}\p{Script=Cyrillic}\p{N}_]+|\s+|[\s\S]/gu;

// The lines of the comparison of two texts: { kind: "same" | "removed" | "added", text, before,
// after, parts }. before and after are the numbers of the line in each text, from 1. A changed line
// that resembles the one it replaced has parts: { text, changed }.
export function diffLines(before, after) {
  const a = splitLines(before);
  const b = splitLines(after);
  const lines = [];
  let removed = [];
  let added = [];
  const flush = () => {
    markWords(removed, added);
    pushAll(lines, removed);
    pushAll(lines, added);
    removed = [];
    added = [];
  };
  for (const [kind, i, j] of diff(a, b, MAX_LINE_COST)) {
    if (kind === "same") {
      flush();
      lines.push({ kind, text: a[i], before: i + 1, after: j + 1 });
    } else if (kind === "removed") {
      removed.push({ kind, text: a[i], before: i + 1, after: null });
    } else {
      added.push({ kind, text: b[j], before: null, after: j + 1 });
    }
  }
  flush();
  return lines;
}

export function splitLines(text) {
  if (text == null || text === "") {
    return [];
  }
  const lines = text.split(/\r\n|\r|\n/);
  // A line break at the end does not start another line.
  if (lines[lines.length - 1] === "") {
    lines.pop();
  }
  return lines;
}

// The lines to show: those that changed, with `context` unchanged lines around them. The other
// unchanged lines are grouped as { kind: "skipped", lines }.
export function collapse(lines, context) {
  const items = [];
  let start = 0;
  while (start < lines.length) {
    if (lines[start].kind !== "same") {
      items.push(lines[start]);
      start++;
      continue;
    }
    let end = start;
    while (end < lines.length && lines[end].kind === "same") {
      end++;
    }
    const keepFirst = start === 0 ? 0 : context;
    const keepLast = end === lines.length ? 0 : context;
    // Hiding a single line saves nothing.
    if (end - start > keepFirst + keepLast + 1) {
      pushAll(items, lines.slice(start, start + keepFirst));
      items.push({ kind: "skipped", lines: lines.slice(start + keepFirst, end - keepLast) });
      pushAll(items, lines.slice(end - keepLast, end));
    } else {
      pushAll(items, lines.slice(start, end));
    }
    start = end;
  }
  return items;
}

export function countChanges(lines) {
  let added = 0;
  let removed = 0;
  for (const line of lines) {
    if (line.kind === "added") {
      added++;
    } else if (line.kind === "removed") {
      removed++;
    }
  }
  return { added, removed };
}

// Pairs each removed line of one change with the next added line that resembles it, keeping their
// order, and marks the words that differ. A line added in between does not stop the lines after it
// from being paired. Large changes only pair lines at the same position.
function markWords(removed, added) {
  if (removed.length * added.length > MAX_PAIRINGS) {
    const count = Math.min(removed.length, added.length);
    for (let index = 0; index < count; index++) {
      pair(removed[index], added[index]);
    }
    return;
  }
  let next = 0;
  for (const line of removed) {
    for (let index = next; index < added.length; index++) {
      if (pair(line, added[index])) {
        next = index + 1;
        break;
      }
    }
  }
}

function pair(removed, added) {
  const parts = wordParts(removed.text, added.text);
  if (parts == null) {
    return false;
  }
  removed.parts = parts.before;
  added.parts = parts.after;
  return true;
}

function wordParts(beforeLine, afterLine) {
  const a = beforeLine.match(TOKEN) ?? [];
  const b = afterLine.match(TOKEN) ?? [];
  const before = [];
  const after = [];
  let unchanged = 0;
  for (const [kind, i, j] of diff(a, b, MAX_WORD_COST)) {
    if (kind === "same") {
      unchanged += a[i].length;
      addPart(before, a[i], false);
      addPart(after, b[j], false);
    } else if (kind === "removed") {
      addPart(before, a[i], true);
    } else {
      addPart(after, b[j], true);
    }
  }
  if (unchanged / Math.max(beforeLine.length, afterLine.length, 1) < MIN_SIMILARITY) {
    return null;
  }
  return { before, after };
}

function addPart(parts, text, changed) {
  const last = parts[parts.length - 1];
  if (last != null && last.changed === changed) {
    last.text += text;
  } else {
    parts.push({ text, changed });
  }
}

// The steps that turn a into b: ["same", i, j], ["removed", i, -1] or ["added", -1, j].
function diff(a, b, maxCost) {
  let start = 0;
  while (start < a.length && start < b.length && a[start] === b[start]) {
    start++;
  }
  let endA = a.length;
  let endB = b.length;
  while (endA > start && endB > start && a[endA - 1] === b[endB - 1]) {
    endA--;
    endB--;
  }
  const steps = [];
  for (let i = 0; i < start; i++) {
    steps.push(["same", i, i]);
  }
  const middle = myers(a, start, endA, b, start, endB, maxCost);
  if (middle != null) {
    pushAll(steps, middle);
  } else {
    for (let i = start; i < endA; i++) {
      steps.push(["removed", i, -1]);
    }
    for (let j = start; j < endB; j++) {
      steps.push(["added", -1, j]);
    }
  }
  for (let offset = 0; offset < a.length - endA; offset++) {
    steps.push(["same", endA + offset, endB + offset]);
  }
  return steps;
}

// The shortest steps between a[aStart, aEnd) and b[bStart, bEnd), or null if they need more than
// maxCost removed and added items.
function myers(a, aStart, aEnd, b, bStart, bEnd, maxCost) {
  const n = aEnd - aStart;
  const m = bEnd - bStart;
  const limit = Math.min(n + m, maxCost);
  const offset = limit + 1;
  // The furthest x reached on each diagonal k = x - y, at index k + offset.
  const v = new Int32Array(2 * limit + 3);
  // For each cost d, v as it was before: the diagonals -d - 1 to d + 1.
  const trace = [];
  for (let d = 0; d <= limit; d++) {
    trace.push(v.slice(offset - d - 1, offset + d + 2));
    for (let k = -d; k <= d; k += 2) {
      let x =
        k === -d || (k !== d && v[offset + k - 1] < v[offset + k + 1])
          ? v[offset + k + 1]
          : v[offset + k - 1] + 1;
      let y = x - k;
      while (x < n && y < m && a[aStart + x] === b[bStart + y]) {
        x++;
        y++;
      }
      v[offset + k] = x;
      if (x >= n && y >= m) {
        return backtrack(trace, n, m, aStart, bStart);
      }
    }
  }
  return null;
}

function backtrack(trace, n, m, aStart, bStart) {
  const steps = [];
  let x = n;
  let y = m;
  for (let d = trace.length - 1; d > 0; d--) {
    const v = trace[d];
    const at = (k) => v[k + d + 1];
    const k = x - y;
    const down = k === -d || (k !== d && at(k - 1) < at(k + 1));
    const previousK = down ? k + 1 : k - 1;
    const previousX = at(previousK);
    const previousY = previousX - previousK;
    while (x > previousX && y > previousY) {
      steps.push(["same", aStart + x - 1, bStart + y - 1]);
      x--;
      y--;
    }
    if (down) {
      steps.push(["added", -1, bStart + y - 1]);
    } else {
      steps.push(["removed", aStart + x - 1, -1]);
    }
    x = previousX;
    y = previousY;
  }
  while (x > 0 && y > 0) {
    steps.push(["same", aStart + x - 1, bStart + y - 1]);
    x--;
    y--;
  }
  return steps.reverse();
}

// Without spreading, which fails for very long arrays.
function pushAll(target, items) {
  for (const item of items) {
    target.push(item);
  }
}
