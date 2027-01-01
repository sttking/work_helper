import * as SecureStore from "expo-secure-store";
import { type Attempts, readAttempts } from "../core/handoff";
import { serverOrigin } from "../core/address";

const SERVER = "server";
const ATTEMPTS = "signInAttempts";
const OPENED = "openedNotice";
const LANGUAGE = "language";

export async function keptServer(): Promise<string | null> {
  const raw = await SecureStore.getItemAsync(SERVER).catch(() => null);
  return raw === null ? null : serverOrigin(raw);
}

export async function keepServer(origin: string): Promise<void> {
  await SecureStore.setItemAsync(SERVER, origin);
}

/** The language of the person who used the app last. */
export async function keptLanguage(): Promise<string | null> {
  return SecureStore.getItemAsync(LANGUAGE).catch(() => null);
}

export async function keepLanguage(language: string): Promise<void> {
  await SecureStore.setItemAsync(LANGUAGE, language).catch(() => {});
}

export async function keptAttempts(): Promise<Attempts> {
  return readAttempts(await SecureStore.getItemAsync(ATTEMPTS).catch(() => null));
}

export async function keepAttempts(a: Attempts): Promise<void> {
  await SecureStore.setItemAsync(ATTEMPTS, JSON.stringify(a));
}

/** The last pressed notification that was followed. */
export async function keptOpened(): Promise<string | null> {
  return SecureStore.getItemAsync(OPENED).catch(() => null);
}

export async function keepOpened(n: string): Promise<void> {
  await SecureStore.setItemAsync(OPENED, n).catch(() => {});
}
