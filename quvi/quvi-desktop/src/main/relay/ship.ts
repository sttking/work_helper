// A delivery (`ship_send`) on a `key` domain, run by this PC as the person's own account: the app's own confirm window →
// download from quring's own origin (resumed when a part is there) → sha256 check → SFTP upload to the pinned directory
// over the conversation's kept connection, resumed after a prefix-hash check (core/shipUpload.ts) → remote size and
// sha256sum check → a report per stage. For a customer whose VPN is a full tunnel the sequence splits: [내려받기만] before
// the VPN, then the tray's "받아 둔 반입 패키지 보내기" while on it — that half needs no quring, and its reports wait on
// disk until quring answers (core/reportQueue.ts).
import { createHash } from "node:crypto";
import fs from "node:fs";
import path from "node:path";
import { Readable, Transform } from "node:stream";
import { pipeline } from "node:stream/promises";
import type { ReadableStream as WebReadableStream } from "node:stream/web";
import { app } from "electron";
import { type ShipReport, shipPackagePath, shipReportPath } from "@contracts/ship";
import { errorText } from "../../core/format";
import { type KeptConnections, type KeptKey, keptSigOf } from "../../core/keptConnections";
import { shellQuote } from "../../core/remotePath";
import { type QueuedReport, ReportQueue, reportOutcome } from "../../core/reportQueue";
import { type RunningSet, STOPPED } from "../../core/running";
import { ensureShipDir } from "../../core/shipDir";
import { type LocalShip, localShipOf, type ShipCallView, type ShipJob, shipJobOf, shipLabel, shipWhat } from "../../core/shipSend";
import { putFrom, startPoint } from "../../core/shipUpload";
import type { PinnedTarget } from "../../core/target";
import { visible } from "../../core/visible";
import { ApiError, type QuringApi } from "../api";
import { showMessage } from "../message";
import type { PinStore } from "../pinStore";
import type { MainWindow } from "../window";
import { type CallIo, Refused, type RelayResult } from "./callKinds";
import { ensurePinned, type KeyRoutes } from "./pinning";
import { postResult } from "./relay";
import { connect, exec, type KeptSsh, openSftp } from "./ssh";
import { say } from "../../core/i18n";

type Mode = "send" | "download-only";

const TITLE = (): string => say("ship.title");
const CANCELLED = (): string => say("ship.canceled");
const ALREADY = (): string => say("ship.already");
const VPN_HINT = (): string => say("ship.vpnHint");

/** [지금 모두 중지] ended the run. */
class Stopped extends Error {
  constructor() {
    super(say("ship.stopped"));
  }
}

export interface ShipRunnerDeps {
  api: QuringApi;
  pins: PinStore<PinnedTarget>;
  routes: KeyRoutes;
  /** The conversations' kept connections — an agent's delivery uploads over its conversation's and leaves it open. */
  kept: KeptConnections<KeptSsh>;
  window: MainWindow;
  /** This device's name, sent with every report. */
  device: string;
  /** Where a running delivery is listed, so [지금 모두 중지] stops it. */
  running: RunningSet | null;
  /** What the tray lists changed. */
  onChange(): void;
}

export class ShipRunner {
  private readonly root = path.join(app.getPath("userData"), "ship");
  private readonly busy = new Set<string>();
  private readonly reports: ReportQueue;

  constructor(private readonly d: ShipRunnerDeps) {
    this.reports = new ReportQueue(fileStorage(path.join(this.root, "reports.json")), (item) => this.sendReport(item));
  }

  /** Sends the stage reports still waiting — after sign-in changes, when quring may answer again. */
  flush(): Promise<void> {
    return this.reports.flush();
  }

  /**
   * `ship_send` from a conversation (`CallHandler.own`): the confirm window is the approval. Resolves once the decision is
   * made, so the line of approvals does not wait for the transfer; the transfer goes on and posts the result itself.
   */
  agentSend(c: ShipCallView & { expiresAt: string }, io: CallIo): Promise<void> {
    let release = () => {};
    const decided = new Promise<void>((r) => (release = r));
    return Promise.race([decided, this.agentFlow(c, io, () => release())]);
  }

  private async agentFlow(c: ShipCallView & { expiresAt: string }, io: CallIo, onDecided: () => void): Promise<void> {
    let decided = false;
    try {
      await this.guard(c.id, true, async () => {
        if (Date.parse(c.expiresAt) <= Date.now()) return;
        const job = shipJobOf(c);
        const pin = await ensurePinned(this.d.pins, job.domain, job.target, this.d.routes);
        const ready = this.ready(job);
        const mode = await this.confirmAgent(job, pin, ready);
        decided = true;
        const counts = await io.decide(mode !== null, mode === null ? CANCELLED() : undefined);
        onDecided();
        if (!counts || mode === null) return;
        const summary = await this.run(job, pin, mode, ready, true);
        // [내려받기만] posts no result: the call stays approved, and the tray's send ends it.
        if (mode === "send") await io.sendResult({ ok: true, stdout: summary });
        else void this.tellDownloaded(job);
      });
    } catch (e) {
      if (!decided) await io.decide(false, errorText(e), false);
      else await io.sendResult({ ok: false, error: e instanceof Stopped ? STOPPED() : errorText(e) });
    } finally {
      onDecided();
    }
  }

  /** The tray's send of a package downloaded earlier — works with quring out of reach (a full-tunnel VPN). */
  async sendDownloaded(id: string): Promise<void> {
    await this.guard(id, false, async () => {
      const local = this.local(id);
      if (!local?.verified || !fs.existsSync(this.packageFile(local.job))) throw new Refused(say("ship.noneKept"));
      const job = local.job;
      // The target quring named when the package was fetched; the pin must still agree with it.
      const pin = await ensurePinned(this.d.pins, job.domain, job.target, this.d.routes, true);
      const r = await showMessage({
        kind: "question",
        title: TITLE(),
        message: say("ship.sendKept", { what: shipWhat(job.args), where: where(job, pin) }),
        rows: [...detailRows(job, pin), [say("common.conversation"), visible(job.conversation.title)]],
        buttons: [say("ship.send"), say("common.cancel")],
        defaultId: 0,
        cancelId: 1,
      });
      if (r !== 0) return;
      let summary: string;
      try {
        summary = await this.run(job, pin, "send", true, false);
      } catch (e) {
        void this.postResult(job.id, { ok: false, error: e instanceof Stopped ? STOPPED() : errorText(e) });
        throw e;
      }
      void this.postResult(job.id, { ok: true, stdout: summary });
      void showMessage({ kind: "info", title: TITLE(), message: say("ship.sent", { domain: job.domain, what: shipWhat(job.args) }), detail: summary });
    });
  }

  /** The packages downloaded and checked here, waiting for the tray's send. */
  downloaded(): { id: string; label: string }[] {
    let names: fs.Dirent[];
    try {
      names = fs.readdirSync(this.root, { withFileTypes: true });
    } catch {
      return [];
    }
    const out: { id: string; label: string }[] = [];
    for (const e of names) {
      if (!e.isDirectory()) continue;
      const l = this.local(e.name);
      if (l?.verified && l.job.id === e.name) out.push({ id: l.job.id, label: shipLabel(l.job) });
    }
    return out;
  }

  // ---- the sequence ----

  /** The transfer after the decision, listed as running while it goes. `keep`: upload over the conversation's kept connection. */
  private async run(job: ShipJob, pin: PinnedTarget, mode: Mode, ready: boolean, keep: boolean): Promise<string> {
    const ctl = new AbortController();
    this.d.running?.add(job.id, job.domain, `${TITLE()} ${job.args.name}`, () => ctl.abort(new Stopped()));
    try {
      const file = this.packageFile(job);
      if (!ready) await this.download(job, file, ctl.signal);
      if (mode === "download-only") {
        if (ready) this.report(job.id, { stage: "DOWNLOADED" });
        return say("ship.received", { what: shipWhat(job.args) });
      }
      return await this.upload(job, pin, file, keep, ctl);
    } finally {
      this.d.running?.remove(job.id);
      this.progress(-1);
    }
  }

  private async download(job: ShipJob, file: string, signal: AbortSignal): Promise<void> {
    fs.mkdirSync(path.dirname(file), { recursive: true });
    this.saveLocal({ job, verified: false });
    this.report(job.id, { stage: "DOWNLOADING" });
    const part = file + ".part";
    try {
      const have = fs.existsSync(part) ? fs.statSync(part).size : 0;
      let res = await this.fetchPackage(job.id, have, signal);
      // 416: the part is not a prefix of this package any more. A range other than the one asked: not trusted either.
      const resumedAsAsked = res.status === 206 && (res.headers.get("content-range") ?? "").startsWith(`bytes ${have}-`);
      if (res.status === 416 || (res.status === 206 && !resumedAsAsked)) {
        await res.body?.cancel().catch(() => undefined);
        fs.rmSync(part, { force: true });
        res = await this.fetchPackage(job.id, 0, signal);
      }
      if (!res.ok || !res.body) throw new Error(say("ship.http", { status: res.status }));
      const resumed = res.status === 206 && have > 0;
      let done = resumed ? have : 0;
      const size = job.args.size;
      const counter = new Transform({
        transform: (chunk: Buffer, _enc, cb) => {
          done += chunk.length;
          if (done > size) return cb(new Error(say("ship.bigger", { size })));
          this.progress(size > 0 ? done / size : 2);
          cb(null, chunk);
        },
      });
      await pipeline(Readable.fromWeb(res.body as WebReadableStream<Uint8Array>), counter, fs.createWriteStream(part, { flags: resumed ? "a" : "w" }), { signal });
      this.progress(-1);
      const hash = await sha256File(part);
      if (hash !== job.args.sha256) {
        fs.rmSync(part, { force: true });
        throw new Error(say("ship.hashDiffers", { hash }));
      }
      fs.renameSync(part, file);
      this.saveLocal({ job, verified: true });
      this.report(job.id, { stage: "DOWNLOADED" });
    } catch (e) {
      const err = signal.aborted ? reasonOf(signal) : e;
      this.report(job.id, { stage: "FAILED", error: errorText(err) });
      throw err;
    }
  }

  private fetchPackage(id: string, from: number, signal: AbortSignal): Promise<Response> {
    const headers: Record<string, string> = { Accept: "application/octet-stream" };
    if (from > 0) headers["Range"] = `bytes=${from}-`;
    return this.d.api.fetch(shipPackagePath(id), { headers, signal });
  }

  private async upload(job: ShipJob, pin: PinnedTarget, file: string, keep: boolean, ctl: AbortController): Promise<string> {
    const { args } = job;
    let resumed = 0;
    const resumeFields = () => (resumed > 0 ? { resumedFrom: resumed } : {});
    try {
      if ((await sha256File(file)) !== args.sha256) {
        this.forget(job.id);
        throw new Error(say("ship.keptHashDiffers"));
      }
      const conn = await until(this.connection(job, pin, keep), ctl.signal);
      // The kept connection closing ([지금 모두 중지], a sign-out, a drop) ends the upload: what it waited on never answers.
      const onClose = () => ctl.abort(new Error(say("ship.targetCut")));
      conn.client.once("close", onClose);
      try {
        const s = await until(openSftp(conn.client), ctl.signal);
        try {
          return await until(
            (async () => {
              // The directory as the target resolves it: `~/qv` is the home's `qv`, and what is told at the end is where it went.
              const remoteDir = await ensureShipDir(s, pin.quring.dir);
              const remote = `${remoteDir.replace(/\/+$/, "")}/${args.name}`;
              resumed = await startPoint(s, file, remote, args.size, (n) => remotePrefixHash(conn, remote, n));
              this.report(job.id, { stage: "UPLOADING", ...resumeFields() });
              await putFrom(s, file, remote, resumed, args.size, (done) => this.progress(args.size > 0 ? done / args.size : 2));
              this.progress(-1);
              this.report(job.id, { stage: "VERIFYING", ...resumeFields(), ...(resumed > 0 ? { sentBytes: args.size } : {}) });
              const size = await new Promise<number>((resolve, reject) =>
                s.stat(remote, (err, st) => (err ? reject(new Error(say("ship.remoteCheck", { error: err.message }))) : resolve(st.size))),
              );
              if (size !== args.size) throw new Error(say("ship.remoteSize", { size, expected: args.size }));
              // sha256sum where the target has it; without it the size check stands alone (remoteVerified false).
              const hash = await remoteHash(conn, remote);
              if (hash !== null && hash !== args.sha256) throw new Error(say("ship.remoteHash", { hash }));
              // A resume trusted bytes already there on the target's own hash; with none now, nothing vouches for the file.
              if (hash === null && resumed > 0) throw new Error(say("ship.resumedUnchecked"));
              const remoteVerified = hash !== null;
              this.report(job.id, { stage: "DONE", remoteVerified, ...resumeFields(), ...(resumed > 0 ? { sentBytes: args.size } : {}) });
              this.forget(job.id);
              const checked = remoteVerified ? say("ship.checkedBoth") : say("ship.checkedSize");
              const from = resumed > 0 ? say("ship.resumed", { resumed }) : "";
              return say("ship.uploaded", { what: shipWhat(args), host: pin.quring.host, remote, checked, from });
            })(),
            ctl.signal,
          );
        } finally {
          s.end();
        }
      } finally {
        conn.client.off("close", onClose);
        if (!keep) conn.close();
      }
    } catch (e) {
      const err = ctl.signal.aborted ? reasonOf(ctl.signal) : e;
      // quring takes no stage after FAILED, so while the tray still offers the package it is only back to downloaded.
      this.report(job.id, this.ready(job) ? { stage: "DOWNLOADED" } : { stage: "FAILED", error: errorText(err) });
      throw err;
    }
  }

  /**
   * The connection to upload over. `keep` (an agent's delivery): the conversation's kept one, made now and kept when there
   * is none, as a remote server's call does. Otherwise (the tray): the kept one when there is one, else one of its own.
   */
  private async connection(job: ShipJob, pin: PinnedTarget, keep: boolean): Promise<KeptSsh> {
    const key: KeptKey = { conversation: job.conversation.id, kind: "key", host: job.domain };
    const sig = keptSigOf(pin);
    if (keep || this.d.kept.has(key, sig)) {
      const { conn } = await this.d.kept.get(key, sig, async () => {
        const made = await connect(pin, this.d.pins, { keepalive: true });
        const kept: KeptSsh = { client: made.client, close: made.close };
        made.onClose(() => this.d.kept.dropped(key, kept));
        return kept;
      });
      return { client: conn.client, close: () => undefined };
    }
    return connect(pin, this.d.pins);
  }

  /**
   * Queues a stage report and sends it in the background: it is on disk before this returns, and the sequence does not wait
   * on quring — with a full-tunnel VPN up, quring does not answer until the VPN is down.
   */
  private report(id: string, r: Omit<ShipReport, "device">): void {
    void this.reports.report(id, { ...r, device: this.d.device });
  }

  private async sendReport(item: QueuedReport) {
    try {
      await this.d.api.postJson(shipReportPath(item.jobId), item.report);
      return reportOutcome(200);
    } catch (e) {
      return reportOutcome(e instanceof ApiError ? e.status : null);
    }
  }

  /** The tray's result: best effort — quring may be out of reach, or may have closed the call for want of one. */
  private async postResult(id: string, r: RelayResult): Promise<void> {
    try {
      await postResult(this.d.api, id, r);
    } catch (e) {
      console.warn("[ship] result", id, errorText(e));
    }
  }

  // ---- windows ----

  /** The confirm window of a conversation's request: [보내기] [내려받기만] [취소] — it is an agent's request, so 취소 is the default. */
  private async confirmAgent(job: ShipJob, pin: PinnedTarget, ready: boolean): Promise<Mode | null> {
    const what = shipWhat(job.args);
    const r = await showMessage({
      kind: "question",
      panel: true,
      title: say("ship.asked", { title: TITLE() }),
      message: ready ? say("ship.sendKept", { what, where: where(job, pin) }) : say("ship.sendHeading", { where: where(job, pin), what }),
      rows: [...detailRows(job, pin), [say("common.conversation"), visible(job.conversation.title)]],
      detail: say("ship.sendBody", { vpnHint: VPN_HINT() }),
      buttons: [say("ship.send"), say("ship.downloadOnly"), say("common.cancel")],
      defaultId: 2,
      cancelId: 2,
    });
    return r === 0 ? "send" : r === 1 ? "download-only" : null;
  }

  private async tellDownloaded(job: ShipJob): Promise<void> {
    await showMessage({
      kind: "info",
      title: TITLE(),
      message: say("ship.kept", { what: shipWhat(job.args) }),
      detail: say("ship.keptHint"),
    });
  }

  // ---- bookkeeping ----

  /** One run per call at a time; a refusal or failure is shown to the person (and rethrown for a relayed call). */
  private async guard(id: string, rethrow: boolean, body: () => Promise<void>): Promise<void> {
    if (this.busy.has(id)) {
      void showMessage({ kind: "info", title: TITLE(), message: ALREADY() });
      if (rethrow) throw new Refused(ALREADY());
      return;
    }
    this.busy.add(id);
    try {
      await body();
    } catch (e) {
      if (!(e instanceof Stopped)) void showMessage({ kind: "error", title: TITLE(), message: say("ship.unfinished"), error: errorText(e) });
      if (rethrow) throw e;
    } finally {
      this.busy.delete(id);
      this.d.onChange();
    }
  }

  /** A verified copy of this very package is here: no download. */
  private ready(job: ShipJob): boolean {
    const l = this.local(job.id);
    if (!l) return false;
    const same = l.job.args.sha256 === job.args.sha256 && l.job.args.name === job.args.name && l.job.args.size === job.args.size;
    if (!same) {
      this.forget(job.id);
      return false;
    }
    return l.verified && fs.existsSync(this.packageFile(job));
  }

  private dir(id: string): string {
    return path.join(this.root, id);
  }

  private packageFile(job: ShipJob): string {
    return path.join(this.dir(job.id), job.args.name);
  }

  private local(id: string): LocalShip | null {
    try {
      return localShipOf(JSON.parse(fs.readFileSync(path.join(this.dir(id), "job.json"), "utf8")));
    } catch {
      return null;
    }
  }

  private saveLocal(l: LocalShip): void {
    fs.mkdirSync(this.dir(l.job.id), { recursive: true });
    fs.writeFileSync(path.join(this.dir(l.job.id), "job.json"), JSON.stringify(l));
    this.d.onChange();
  }

  /** Done (or unusable): the package and its note go. */
  private forget(id: string): void {
    fs.rmSync(this.dir(id), { recursive: true, force: true });
    this.d.onChange();
  }

  private progress(fraction: number): void {
    const win = this.d.window.win;
    if (!win.isDestroyed()) win.setProgressBar(fraction);
  }
}

/** `<domain> <host>:<dir>`, as pinned. */
function where(job: ShipJob, pin: PinnedTarget): string {
  return `${job.domain} ${pin.quring.host}:${visible(pin.quring.dir)}`;
}

function detailRows(job: ShipJob, pin: PinnedTarget): [string, string][] {
  return [
    [say("ship.package"), `${visible(job.args.name)} (${job.args.size} bytes)`],
    ["sha256", job.args.sha256],
    ...(pin.quring.jumpHost ? [[say("common.via"), pin.quring.jumpHost] as [string, string]] : []),
  ];
}

/** The target's sha256 of the first `n` bytes of `remote` — null when it cannot say. */
async function remotePrefixHash(conn: Pick<KeptSsh, "client">, remote: string, n: number): Promise<string | null> {
  return firstHash(await exec(conn, `head -c ${n} -- ${shellQuote(remote)} | sha256sum`).catch(() => null));
}

/** The target's sha256 of `remote` — null when it has no sha256sum or it failed. */
async function remoteHash(conn: Pick<KeptSsh, "client">, remote: string): Promise<string | null> {
  return firstHash(await exec(conn, `sha256sum -- ${shellQuote(remote)}`).catch(() => null));
}

function firstHash(r: Awaited<ReturnType<typeof exec>> | null): string | null {
  if (!r || r.exitCode !== 0) return null;
  const hash = r.stdout.toString().trim().split(/\s+/)[0]?.toLowerCase() ?? "";
  return /^[0-9a-f]{64}$/.test(hash) ? hash : null;
}

/** `p`, or the abort's reason as soon as `signal` aborts — what `p` waits on may never answer once its channel is gone. */
function until<T>(p: Promise<T>, signal: AbortSignal): Promise<T> {
  if (signal.aborted) return Promise.reject(reasonOf(signal));
  return new Promise<T>((resolve, reject) => {
    const onAbort = () => reject(reasonOf(signal));
    signal.addEventListener("abort", onAbort, { once: true });
    p.then(
      (v) => {
        signal.removeEventListener("abort", onAbort);
        resolve(v);
      },
      (e: unknown) => {
        signal.removeEventListener("abort", onAbort);
        reject(e);
      },
    );
  });
}

function reasonOf(signal: AbortSignal): Error {
  const r: unknown = signal.reason;
  return r instanceof Error ? r : new Error(String(r));
}

async function sha256File(file: string): Promise<string> {
  const h = createHash("sha256");
  for await (const chunk of fs.createReadStream(file)) h.update(chunk as Buffer);
  return h.digest("hex");
}

function fileStorage(file: string) {
  return {
    load(): QueuedReport[] {
      try {
        const v = JSON.parse(fs.readFileSync(file, "utf8")) as unknown;
        return Array.isArray(v) ? (v as QueuedReport[]).filter((i) => i && typeof i.jobId === "string") : [];
      } catch {
        return [];
      }
    },
    save(items: QueuedReport[]): void {
      fs.mkdirSync(path.dirname(file), { recursive: true });
      fs.writeFileSync(file + ".tmp", JSON.stringify(items));
      fs.renameSync(file + ".tmp", file);
    },
  };
}
