// A delivery's stage reports that could not reach quring yet. A customer whose VPN is a full tunnel cuts the PC off from
// quring while the package is sent; the reports wait on disk, in order, and go when quring answers again.
import type { ShipReport } from "@contracts/ship";

export interface QueuedReport {
  /** The `ship_send` call's id. */
  jobId: string;
  report: ShipReport;
  /** When the stage happened (ISO) — the report itself may go much later. */
  at: string;
}

/**
 * The outcome of one attempt: `sent`; `retry` — quring was not reachable or not signed in, keep it and stop; `drop` —
 * quring answered that it will never take it (the call is gone, or its final stage was taken), forget it and go on.
 */
export type SendOutcome = "sent" | "retry" | "drop";

/** What an attempt's answer means: `status` is quring's HTTP status, null when it did not answer at all. */
export function reportOutcome(status: number | null): SendOutcome {
  if (status === null) return "retry";
  if (status >= 200 && status < 300) return "sent";
  if (status === 401 || status === 403 || status === 408 || status === 429 || status >= 500) return "retry";
  return "drop";
}

export interface QueueStorage {
  load(): QueuedReport[];
  save(items: QueuedReport[]): void;
}

export class ReportQueue {
  private items: QueuedReport[];
  private flushing: Promise<void> | null = null;

  constructor(
    private readonly storage: QueueStorage,
    private readonly send: (item: QueuedReport) => Promise<SendOutcome>,
  ) {
    this.items = storage.load();
  }

  /** Queues one report behind the waiting ones (order is kept per device) and tries to send them all. */
  async report(jobId: string, report: ShipReport, at: Date = new Date()): Promise<void> {
    this.items.push({ jobId, report, at: at.toISOString() });
    this.storage.save(this.items);
    await this.flush();
  }

  /** Sends the waiting reports in order, stopping at the first one quring could not take now. */
  flush(): Promise<void> {
    // A drain under way reads the live list, so a report queued meanwhile goes with it.
    if (this.flushing) return this.flushing;
    this.flushing = this.drain().finally(() => {
      this.flushing = null;
    });
    return this.flushing;
  }

  get waiting(): readonly QueuedReport[] {
    return this.items;
  }

  private async drain(): Promise<void> {
    while (this.items.length > 0) {
      const head = this.items[0]!;
      let outcome: SendOutcome;
      try {
        outcome = await this.send(head);
      } catch {
        outcome = "retry";
      }
      if (outcome === "retry") return;
      this.items.shift();
      this.storage.save(this.items);
    }
  }
}
