// The page's side of what the voice may know and do on a window of the app's own (core/askWindow.ts): the words that stand on it, a mark
// around a button, words put into the field for them. It presses nothing, ticks nothing and gives the keyboard to nothing. What must
// not leave the window says so in the page: `data-untold` on a part, with what it holds as its value; `data-names` likewise on what goes
// only when the person asks about it. The agent never gets those names, asked or not, nor what `data-hints` marks: what lets them be guessed,
// as how many there are, how big or of what kind. The value of a field is never told.
import { buttonCalled } from "../core/askButton";
import type { PageAsk } from "../core/askWindow";

const WORDS = "h1, h2, p, dt, dd, pre, li";
const MARKED_MS = 60_000;

const seen = (e: Element) => e.checkVisibility({ visibilityProperty: true });
const NEVER = "[data-untold], .panel-head";
/** What is left out of the words now. */
let left = `${NEVER}, [data-names]`;
const told = (e: Element) => seen(e) && !e.closest(left);

function words(e: Element | null | undefined): string {
  if (!e) return "";
  const copy = e.cloneNode(true) as Element;
  for (const part of copy.querySelectorAll(left)) part.remove();
  // A small label stands apart by its style alone.
  for (const small of copy.querySelectorAll(".source")) small.before(" · ");
  return (copy.textContent ?? "").replace(/[ \t]+/g, " ").trim();
}
const all = <T extends Element>(what: string) => [...document.querySelectorAll<T>(`main ${what}`)];

const buttons = () =>
  all<HTMLButtonElement>("button")
    .filter((b) => told(b) && !b.classList.contains("card-close"))
    .map((el) => ({ el, name: words(el), answers: el.dataset.answers, disabled: el.disabled }));

function lines(): string[] {
  const out: string[] = [];
  for (const e of all("*").filter((one) => one.matches(WORDS))) {
    if (!told(e) || e.parentElement?.closest("li, pre")) continue;
    const said = words(e);
    if (said === "") continue;
    if (e.tagName === "DD" && e.previousElementSibling?.tagName === "DT") out.push(`${words(e.previousElementSibling)}: ${said}`);
    else if (e.tagName !== "DT") out.push(said);
  }
  return out;
}

const isTick = (i: HTMLInputElement) => i.type === "checkbox" || i.type === "radio";
const labelOf = (i: HTMLInputElement) => words(i.labels?.[0]) || i.getAttribute("aria-label") || "";

const kinds = (what: "untold" | "names") => all<HTMLElement>(`[data-${what}]`).filter((e) => seen(e) && e.textContent?.trim()).map((e) => e.dataset[what] ?? "");

function stands() {
  const inputs = all<HTMLInputElement>("input").filter(told);
  return {
    lines: lines(),
    buttons: buttons().map(({ el: _, ...b }) => b),
    choices: inputs.filter(isTick).map((i) => ({ name: labelOf(i), on: i.checked })),
    fields: inputs.filter((i) => !isTick(i)).map((i) => ({ name: labelOf(i), writable: i.dataset.voiceWrites !== undefined })),
  };
}

function read(names: boolean) {
  left = names ? NEVER : `${NEVER}, [data-names]`;
  return { ...stands(), onAsking: names ? [] : kinds("names"), withheld: kinds("untold") };
}

function readForAgent() {
  const before = left;
  left = `${NEVER}, [data-names], [data-hints]`;
  try {
    const { buttons: all, ...rest } = stands();
    // Whether one can be pressed may tell whether something was found.
    return { ...rest, buttons: all.map(({ disabled: _, ...b }) => b) };
  } finally {
    left = before;
  }
}

let marked: { el: HTMLElement; timer: ReturnType<typeof setTimeout> } | null = null;

function unmark(): void {
  if (!marked) return;
  clearTimeout(marked.timer);
  marked.el.removeAttribute("data-ready");
  marked = null;
}

function mark(name: string): "marked" | "disabled" | "none" {
  unmark();
  const found = buttonCalled(buttons().map((b) => ({ ...b, ...(b.answers ? { answers: b.answers } : {}) })), name)
    // A tick here lets the agent reach more, so it is shown and never set.
    ?? buttonCalled(all<HTMLInputElement>("input").filter((i) => told(i) && isTick(i)).map((el) => ({ el, name: labelOf(el), disabled: el.disabled })), name);
  if (!found) return "none";
  const { el } = found;
  el.setAttribute("data-ready", "");
  el.scrollIntoView({ block: "nearest" });
  el.addEventListener("click", unmark, { once: true });
  marked = { el, timer: setTimeout(unmark, MARKED_MS) };
  return el.disabled ? "disabled" : "marked";
}

/** Behind what stands there: what the person typed is theirs. */
function write(text: string): "written" | "too-long" | "none" {
  const field = all<HTMLInputElement>("input[data-voice-writes]").find((i) => told(i) && !i.disabled && i.type === "text");
  if (!field) return "none";
  const next = [field.value.trim(), text.replace(/\s+/g, " ").trim()].filter(Boolean).join(" ");
  if (field.maxLength >= 0 && next.length > field.maxLength) return "too-long";
  field.value = next;
  field.dispatchEvent(new Event("input", { bubbles: true }));
  return "written";
}

export function answer(ask: PageAsk): unknown {
  if (ask.what === "read") return ask.names === "never" ? readForAgent() : read(ask.names);
  return ask.what === "mark" ? mark(ask.button) : write(ask.text);
}
