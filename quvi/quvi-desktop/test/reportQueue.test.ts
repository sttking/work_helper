import { describe, expect, it } from "vitest";
import { type QueuedReport, ReportQueue, reportOutcome, type SendOutcome } from "../src/core/reportQueue";

function memory(initial: QueuedReport[] = []) {
  let saved = initial;
  return { load: () => [...saved], save: (i: QueuedReport[]) => (saved = [...i]), get: () => saved };
}

describe("ReportQueue", () => {
  it("sends at once when quring answers", async () => {
    const sent: string[] = [];
    const store = memory();
    const q = new ReportQueue(store, async (i) => (sent.push(i.report.stage), "sent"));
    await q.report("1", { stage: "DOWNLOADING", device: "pc" });
    expect(sent).toEqual(["DOWNLOADING"]);
    expect(store.get()).toEqual([]);
  });

  it("keeps reports on disk in order while quring is out of reach, and sends them later", async () => {
    let online = false;
    const sent: string[] = [];
    const store = memory();
    const send = async (i: QueuedReport): Promise<SendOutcome> => {
      if (!online) throw new Error("ENETUNREACH");
      sent.push(i.report.stage);
      return "sent";
    };
    const q = new ReportQueue(store, send);
    await q.report("7", { stage: "UPLOADING", device: "pc", resumedFrom: 64 });
    await q.report("7", { stage: "VERIFYING", device: "pc", resumedFrom: 64, sentBytes: 128 });
    await q.report("7", { stage: "DONE", device: "pc", remoteVerified: true });
    expect(sent).toEqual([]);
    expect(store.get().map((i) => i.report.stage)).toEqual(["UPLOADING", "VERIFYING", "DONE"]);

    // the app restarts with the queue on disk
    const again = new ReportQueue(store, send);
    online = true;
    await again.flush();
    expect(sent).toEqual(["UPLOADING", "VERIFYING", "DONE"]);
    expect(store.get()).toEqual([]);
  });

  it("drops a report quring refuses for good and goes on", async () => {
    const sent: string[] = [];
    const q = new ReportQueue(memory(), async (i) => (i.jobId === "1" ? "drop" : (sent.push(i.jobId), "sent")));
    await q.report("1", { stage: "DONE", device: "pc" });
    await q.report("2", { stage: "DONE", device: "pc" });
    expect(sent).toEqual(["2"]);
    expect(q.waiting).toEqual([]);
  });

  it("stops at the first report it must retry", async () => {
    const q = new ReportQueue(memory(), async (i) => (i.report.stage === "UPLOADING" ? "retry" : "sent"));
    await q.report("3", { stage: "UPLOADING", device: "pc" });
    await q.report("3", { stage: "DONE", device: "pc" });
    expect(q.waiting.map((i) => i.report.stage)).toEqual(["UPLOADING", "DONE"]);
  });
});

describe("what quring's answer to a report means", () => {
  it("retries when quring did not answer, is not signed in, cannot now or is busy", () => {
    for (const s of [null, 401, 403, 408, 429, 500, 503]) expect(reportOutcome(s)).toBe("retry");
  });

  it("drops what quring will never take: a final stage taken, not this person's call, a bad body", () => {
    for (const s of [400, 404, 409]) expect(reportOutcome(s)).toBe("drop");
  });

  it("counts a 2xx as sent", () => {
    expect(reportOutcome(200)).toBe("sent");
  });
});
