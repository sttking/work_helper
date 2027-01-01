// The product's name wherever the app itself says it. quring is mostly delivered under a name the customer chose: the
// server's setting wins, then the name this build was given, then the product's own first name — the console's order, so
// the app and the page in it never say two names.
import { fillProduct } from "../../../quvi-web/frontend/src/i18n/product";

// Set by scripts/build.mjs from QUVI_PRODUCT_NAME; absent in a test.
declare const __QUVI_PRODUCT_NAME__: string | undefined;

const FIRST_NAME = "QUVI";
const MAX_NAME = 40;

let fromServer: string | null = null;

/** The name in what a server or a build gave, or null when it gave none that fits on a line. */
export function readName(raw: unknown): string | null {
  if (typeof raw !== "string") return null;
  const name = raw.trim();
  return name === "" || name.length > MAX_NAME || /[\p{Cc}<>{}]/u.test(name) ? null : name;
}

const built = readName(typeof __QUVI_PRODUCT_NAME__ === "string" ? __QUVI_PRODUCT_NAME__ : null);

export function productName(): string {
  return fromServer ?? built ?? FIRST_NAME;
}

/** What the server says the product is called (null: it has no name of its own). True when the name changed. */
export function setServerName(raw: unknown): boolean {
  const before = productName();
  fromServer = readName(raw);
  return productName() !== before;
}

/**
 * A sentence with the product's name in it: `{product}`, or `{product|이|가}` with the particle that fits the name. Only the
 * sentence's own words are filled — a `${value}` (a command, a path, a server's words) stays exactly as it is.
 * ⚠ Filled when it runs: a module constant would keep the name the app had before it asked the server.
 */
export function said(words: TemplateStringsArray, ...values: unknown[]): string {
  return words.map((w, i) => fillProduct(w, productName()) + (i < values.length ? String(values[i]) : "")).join("");
}
