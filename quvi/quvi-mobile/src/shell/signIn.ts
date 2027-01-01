// Google and other identity providers refuse a sign-in inside a web view, so it happens in the system browser.
import * as Crypto from "expo-crypto";
import * as WebBrowser from "expo-web-browser";
import { Linking, Platform } from "react-native";
import { AUTH_CALLBACK, base64Url, begun, finished, loginUrl, parseCallback, take } from "../core/handoff";
import { keepAttempts, keptAttempts } from "./store";

function secret(): string {
  return base64Url(btoa(String.fromCharCode(...Crypto.getRandomBytes(32))));
}

/** Opens the browser on the server's sign-in. `onCallback` gets the address it comes back on, where that does not arrive as a link. */
export async function openSignIn(server: string, onCallback: (url: string) => void): Promise<void> {
  const state = secret();
  const verifier = secret();
  const challenge = base64Url(await Crypto.digestStringAsync(Crypto.CryptoDigestAlgorithm.SHA256, verifier, { encoding: Crypto.CryptoEncoding.BASE64 }));
  // Kept before the browser opens: the system may end this app as soon as it is behind.
  await keepAttempts(begun(await keptAttempts(), { state, verifier, server, startedAt: Date.now() }));
  const url = loginUrl(server, state, challenge);
  if (Platform.OS === "ios") {
    const r = await WebBrowser.openAuthSessionAsync(url, AUTH_CALLBACK);
    if (r.type === "success") onCallback(r.url);
    return;
  }
  // A phone whose browser has no custom tabs still opens the address.
  await WebBrowser.openBrowserAsync(url, { showTitle: true }).catch(() => Linking.openURL(url));
}

export type Handed = { kind: "ours"; state: string; code: string; verifier: string } | { kind: "ignored" } | { kind: "foreign" };

export async function takeCallback(url: string, server: string): Promise<Handed> {
  const cb = parseCallback(url);
  if (cb === null) return { kind: "ignored" };
  const taken = take(await keptAttempts(), cb.state, server, Date.now());
  if (taken.kind === "repeat") return { kind: "ignored" };
  if (taken.kind === "foreign") return { kind: "foreign" };
  await keepAttempts(taken.left);
  return { kind: "ours", state: cb.state, code: cb.code, verifier: taken.attempt.verifier };
}

export async function signedIn(): Promise<void> {
  await keepAttempts(finished(await keptAttempts()));
}
