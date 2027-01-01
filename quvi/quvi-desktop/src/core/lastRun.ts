// How the run before this one ended, from what it left on this PC and what Windows recorded: a run that ended without
// quitting wrote nothing of it, and "the link closed" looks the same for a crash, a sleep and a restart of the PC.
import type { LogLevel } from "./appLog";

/** What a run keeps of itself while it goes on; a run that quits removes it. */
export interface RunMark {
  /** When it was last seen alive. */
  at?: number;
  asleep?: boolean;
  /** Windows said that the session ends. */
  windowsEnding?: boolean;
  /** The app's own pages open: an approval, a message. */
  pages?: number;
  /** PC calls taken up and not over. */
  calls?: number;
  memoryMb?: number;
}

/** A mark no run could finish writing says only that a run began. */
export function parseMark(text: string): RunMark {
  try {
    const v = JSON.parse(text) as unknown;
    return typeof v === "object" && v !== null ? (v as RunMark) : {};
  } catch {
    return {};
  }
}

const iso = (ms: number) => new Date(ms).toISOString();

/** What a run says of the one before it, from the mark that one left: nothing when it quit. */
export function previousRun(mark: RunMark | null, bootedAt: number): (readonly [LogLevel, string])[] {
  if (mark === null) return [];
  const lines: (readonly [LogLevel, string])[] = [
    mark.windowsEnding
      ? ["INFO", "[app] the previous run ended with Windows (a sign-out, a restart or a shutdown)"]
      : ["ERROR", "[app] the previous run ended without quitting (a crash, a forced end or power loss)"],
  ];
  if (typeof mark.at === "number") {
    const pc = bootedAt > mark.at ? `this PC started again at ${iso(bootedAt)}` : `this PC has not restarted since (up from ${iso(bootedAt)})`;
    lines.push([
      "INFO",
      `[app] the previous run was last seen at ${iso(mark.at)}, ${mark.asleep ? "asleep" : "awake"}, with ${mark.pages ?? 0} page(s) of its own open, ${mark.calls ?? 0} PC call(s) under way and ${mark.memoryMb ?? 0} MB; ${pc}`,
    ]);
  }
  return lines;
}

/** Windows' own events that tell why a program or the PC went away, by provider and id. */
const PC_EVENTS: Record<string, string> = {
  "Microsoft-Windows-Kernel-General 12": "Windows started",
  "Microsoft-Windows-Kernel-Power 41": "the PC went down without a shutdown",
  "Microsoft-Windows-Kernel-Power 42": "the PC went to sleep",
  "Microsoft-Windows-Kernel-Power 109": "Windows is shutting down",
  "Microsoft-Windows-Kernel-Power 506": "the PC went to standby",
  "Microsoft-Windows-Kernel-Power 507": "the PC came back from standby",
  "User32 1074": "a restart or a shutdown was asked for",
  "EventLog 6008": "the shutdown before was unexpected",
};

/** The filters of the two logs that are read, for the time between two moments. */
export function eventQueries(from: number, to: number): { log: "Application" | "System"; query: string }[] {
  const time = `TimeCreated[@SystemTime>='${iso(from)}' and @SystemTime<='${iso(to)}']`;
  const ids = [...new Set(Object.keys(PC_EVENTS).map((k) => k.slice(k.lastIndexOf(" ") + 1)))];
  return [
    { log: "Application", query: `*[System[Provider[@Name='Application Error' or @Name='Application Hang'] and ${time}]]` },
    { log: "System", query: `*[System[(${ids.map((id) => `EventID=${id}`).join(" or ")}) and ${time}]]` },
  ];
}

/**
 * The events in `wevtutil`'s XML that say why this app or the PC went away, one line each. Only the names of the program and
 * the part it failed in, and the numbers, are taken: an event also carries paths and people.
 */
export function eventLines(xml: string, exe: string): string[] {
  const lines: string[] = [];
  for (const [event] of xml.matchAll(/<Event[ >][\s\S]*?<\/Event>/g)) {
    const provider = /<Provider[^>]*?\sName=['"]([^'"]*)['"]/.exec(event)?.[1] ?? "";
    const id = /<EventID[^>]*>(\d+)</.exec(event)?.[1] ?? "";
    const at = /SystemTime=['"]([^'"]*)['"]/.exec(event)?.[1] ?? "?";
    const data = [...event.matchAll(/<Data(?:\s[^>]*)?>([^<]*)<\/Data>/g)].map((m) => m[1]!.trim());
    if (provider === "Application Error" || provider === "Application Hang") {
      if (data[0]?.toLowerCase() !== exe.toLowerCase()) continue;
      lines.push(
        provider === "Application Hang"
          ? `${at} ${exe} did not answer and was ended`
          : `${at} ${exe} ${data[1] ?? "?"} failed in ${data[3] ?? "?"} at ${data[7] ?? "?"}, code ${data[6] ?? "?"}`,
      );
      continue;
    }
    const what = PC_EVENTS[`${provider} ${id}`];
    if (what) lines.push(`${at} ${what} (${provider} ${id})`);
  }
  return lines;
}
