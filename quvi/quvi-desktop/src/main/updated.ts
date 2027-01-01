// The update the running version came in by, kept in userData so that it is told once and can be read again (core/changes.ts).
import fs from "node:fs";
import path from "node:path";
import { app } from "electron";
import type { AppUpdated } from "@contracts/native";
import { parseRan, ranNow, toldNow } from "../core/changes";
import { readReceived } from "./receivedUpdate";

/** Called once, at the start. `restartedInto`: the version the app's own restart was for. */
export function updatedNow(restartedInto: string | null): { updated: AppUpdated | null; first: boolean } {
  const file = path.join(app.getPath("userData"), "version-ran.json");
  let raw: string | null = null;
  try {
    raw = fs.readFileSync(file, "utf8");
  } catch {
    // The first start of a version that keeps it.
  }
  const { ran, first } = ranNow(parseRan(raw), restartedInto ?? readReceived()?.version ?? null, app.getVersion(), Date.now());
  let kept = true;
  try {
    if (JSON.stringify(ran) !== raw) fs.writeFileSync(file, JSON.stringify(ran), { mode: 0o600 });
  } catch (e) {
    kept = false;
    console.warn("[updates] the version that runs is not written down:", e instanceof Error ? e.message : e);
  }
  const updated = ran.updatedAt === null ? null : { version: ran.version, at: ran.updatedAt, get changes() { return toldNow(ran.changes); } };
  // Not written down, it would be told at every start.
  return { updated, first: first && kept };
}
