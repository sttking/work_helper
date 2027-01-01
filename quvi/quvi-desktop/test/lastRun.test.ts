import { describe, expect, it } from "vitest";
import { eventLines, eventQueries, parseMark, previousRun } from "../src/core/lastRun";

const T = Date.UTC(2026, 0, 1, 7, 6, 30);
const event = (provider: string, id: number, data: string[] = [], name = "") =>
  `<Event xmlns='http://schemas.microsoft.com/win/2004/08/events/event'><System><Provider Name='${provider}'/><EventID Qualifiers='0'>${id}</EventID>` +
  `<TimeCreated SystemTime='2026-01-01T07:06:31.1234567Z'/></System><EventData>${data.map((d) => `<Data${name && ` Name='${name}'`}>${d}</Data>`).join("")}</EventData></Event>`;

describe("how the previous run ended", () => {
  it("says nothing of a run that quit, and only that it was cut of one that left no more", () => {
    expect(previousRun(null, T)).toEqual([]);
    for (const left of ["", "windows", "{\"at\":1"]) expect(previousRun(parseMark(left), T).map((l) => l[0])).toEqual(["ERROR"]);
  });

  it("tells a restart of the PC from an end of the app alone, and a sleep before it", () => {
    const mark = { at: T, pages: 1, calls: 2, memoryMb: 300 };
    expect(previousRun(mark, T - 3_600_000)[1]![1]).toMatch(/awake, with 1 page.*2 PC call.*300 MB; this PC has not restarted since/);
    expect(previousRun({ ...mark, asleep: true }, T + 60_000)[1]![1]).toMatch(/asleep.*this PC started again at 2026-01-01T07:07:30/);
    expect(previousRun({ ...mark, windowsEnding: true }, T)[0]![0]).toBe("INFO");
  });

  it("takes from Windows' record the part this app failed in, and nothing of other programs, paths or people", () => {
    const failed = ["Quring.exe", "0.5.3.0", "0", "ntdll.dll", "10.0", "0", "c0000005", "0001234", "0x1", "0x2", "C:\\Users\\someone\\Quring.exe"];
    const xml = event("Application Error", 1000, failed) + event("Application Error", 1000, ["other.exe", ...failed.slice(1)]) + "\r\n" + event("Application Error", 1000, failed, "x") + event("Application Hang", 1002, ["quring.exe"]);
    const lines = eventLines(xml, "quring.exe");
    expect(lines).toHaveLength(3);
    expect(lines[0]).toBe("2026-01-01T07:06:31.1234567Z quring.exe 0.5.3.0 failed in ntdll.dll at 0001234, code c0000005");
    expect(lines[1]).toBe(lines[0]);
    expect(lines.join()).not.toContain("someone");
  });

  it("names a sleep, a restart and a power loss, by provider and not by number alone", () => {
    const xml = event("Microsoft-Windows-Kernel-Power", 42) + event("User32", 1074, ["x", "someone"]) + event("Another", 12) + event("Microsoft-Windows-Kernel-Power", 41);
    expect(eventLines(xml, "quring.exe").map((l) => l.replace(/^\S+ /, ""))).toEqual([
      "the PC went to sleep (Microsoft-Windows-Kernel-Power 42)",
      "a restart or a shutdown was asked for (User32 1074)",
      "the PC went down without a shutdown (Microsoft-Windows-Kernel-Power 41)",
    ]);
    for (const q of eventQueries(T, T + 1000)) expect(q.query).toContain("@SystemTime>='2026-01-01T07:06:30.000Z' and @SystemTime<='2026-01-01T07:06:31.000Z'");
  });
});
