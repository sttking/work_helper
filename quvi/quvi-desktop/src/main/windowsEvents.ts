// What Windows recorded of the app and the PC around the end of a run (core/lastRun.ts), read with its own tool. No memory
// dump is made instead: it would write to the disk what the app keeps in memory only.
import { execFile } from "node:child_process";
import path from "node:path";
import { eventLines, eventQueries } from "../core/lastRun";
import { errorText } from "../core/format";

const AROUND_MS = 60_000;
const READ_MS = 20_000;
/** Newest first, so what a long absence leaves out is the oldest. */
const EVENTS_MAX = 30;

/** Writes what Windows recorded between the last sight of the run before and now. */
export async function tellWindowsEvents(lastSeen: number): Promise<void> {
  const tool = path.join(process.env["SystemRoot"] ?? "C:\\Windows", "System32", "wevtutil.exe");
  const read = (log: string, query: string) =>
    new Promise<string>((done, failed) =>
      execFile(tool, ["qe", log, `/q:${query}`, "/f:xml", `/c:${EVENTS_MAX}`, "/rd:true"], { windowsHide: true, timeout: READ_MS, maxBuffer: 8 * 1024 * 1024 }, (e, out) =>
        e ? failed(e) : done(out),
      ),
    );
  let found = 0;
  for (const { log, query } of eventQueries(lastSeen - AROUND_MS, Date.now())) {
    try {
      for (const line of eventLines(await read(log, query), path.basename(process.execPath)).reverse()) {
        found++;
        console.log(`[app] Windows recorded: ${line}`);
      }
    } catch (e) {
      found++;
      console.warn(`[app] Windows' ${log} record was not read:`, errorText(e).split("\n")[0]);
    }
  }
  if (found === 0) console.log("[app] Windows recorded no failure of the app and no sleep, restart or shutdown around the end of the previous run");
}
