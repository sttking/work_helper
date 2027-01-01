// The app's own sign-in screen: which buttons it has. The server says how its people sign in (`GET /api/auth/options`, open before the
// sign-in); every one of the ways goes on in the system browser, so the screen has no field for a password.

/** What a button of the screen asks for. `browser`: the server's own sign-in page, whatever it offers. */
export type SignInWay = "idp" | "browser" | "signup";

export interface SignInOptions {
  /** What the deployment calls its identity provider; null when it has none. */
  idpName: string | null;
  password: boolean;
  signup: boolean;
}

/** Null for an answer that is not the server's options. */
export function parseSignInOptions(raw: unknown): SignInOptions | null {
  if (typeof raw !== "object" || raw === null) return null;
  const o = raw as Record<string, unknown>;
  if (typeof o["passwordLogin"] !== "boolean") return null;
  const name = o["idpName"];
  return { idpName: typeof name === "string" && name.trim() !== "" ? name : null, password: o["passwordLogin"], signup: o["signup"] === true };
}

/** The buttons, the main one first. There is always one: a server that did not answer is asked again by the browser. */
export function signInWays(o: SignInOptions | null): readonly SignInWay[] {
  const ways: SignInWay[] = [];
  if (o?.idpName) ways.push("idp");
  if (!o?.idpName || o.password) ways.push("browser");
  if (o?.signup) ways.push("signup");
  return ways;
}

export const isSignInWay = (v: unknown): v is SignInWay => v === "idp" || v === "browser" || v === "signup";
