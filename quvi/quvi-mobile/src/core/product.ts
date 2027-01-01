// The product's name wherever the shell itself says it: the connected server's setting, then the name this build was given,
// then the product's own first name — the order the page on the server follows too.

export const FIRST_NAME = "QUVI";
const MAX_NAME = 40;

/** The name in what a server or a build gave, or null when it gave none that fits on a line. */
export function readName(raw: unknown): string | null {
  if (typeof raw !== "string") return null;
  const name = raw.trim();
  return name === "" || name.length > MAX_NAME || /[\u0000-\u001f\u007f-\u009f<>{}]/.test(name) ? null : name;
}

export function productOf(fromServer: unknown, built: unknown): string {
  return readName(fromServer) ?? readName(built) ?? FIRST_NAME;
}
