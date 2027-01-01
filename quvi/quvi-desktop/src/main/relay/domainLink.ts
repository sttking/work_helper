// The relay link's part for a customer domain whose account the server keeps (`auth: "password"`): the SSH session runs on
// the server and this PC
//  - opens a connection to a domain's pinned address when asked, only if the pin allows it (`open`), over `tcpDial` or the
//    domain's route (a jump VM entered with the person's own one-off key and certificate);
//  - answers what the server asks the person: a host key seen for the first time (`hostkey_confirm`), keyboard-interactive
//    prompts such as an OTP (`prompt`);
//  - carries the person's 작업 공간 on the domain: its terminals (`shell_*`) and its files pane (`sftp_*`).
// When a socket ends what ran over it ends too (`onDown`); while the server is being replaced there are two, and a terminal
// or a files pane stays on the one it was opened on ({@link ServerSessions}). The messages are parsed by core/domainMessages.ts.
import net from "node:net";
import type { Duplex } from "node:stream";
import type { DomainQuestionMsg, SessionMsg, SftpRequest, SftpResultMsg } from "@contracts/ssh";
import { parseDomainMessage, parseSessionMessage } from "../../core/domainMessages";
import type { ExtensionMessage } from "../../core/relayProtocol";
import type { RemoteSftp } from "../workspace/remoteFiles";
import type { DomainOpen, LinkDown, LinkExtension, LinkPort, LinkSource } from "./link";
import { say } from "../../core/i18n";

/** A shell whose SSH session runs on the server. */
export interface RemoteShell {
  write(data: string): void;
  resize(cols: number, rows: number): void;
  close(): void;
  onOutput(cb: (data: string) => void): void;
  onExit(cb: (message: string) => void): void;
}

/** What the person is asked when the server needs an answer from them. */
export interface LinkQuestions {
  /** A host key seen for the first time: may it be pinned? */
  hostKey(m: Extract<DomainQuestionMsg, { type: "hostkey_confirm" }>): Promise<boolean>;
  /** keyboard-interactive prompts (OTP); null when the person closed the window. */
  prompt(m: Extract<DomainQuestionMsg, { type: "prompt" }>): Promise<string[] | null>;
}

interface ShellEntry {
  output: ((d: string) => void) | null;
  exit: ((m: string) => void) | null;
  pending: string[];
  ended: string | null;
}

const NO_LINK = (): string => say("link.noRelay");

/** A TCP connection from this PC to `host:port` — the `customer_vpn` route. */
export function tcpDial(_domain: string, host: string, port: number): Promise<Duplex> {
  return new Promise((resolve, reject) => {
    const sock = net.connect({ host, port });
    sock.once("connect", () => {
      sock.off("error", reject);
      resolve(sock);
    });
    sock.once("error", reject);
  });
}

/** The terminals and files panes of one socket. Their ids are its server's, and another server may give the same ones. */
class ServerSessions {
  private readonly shells = new Map<string, ShellEntry>();
  private readonly opening = new Map<string, { resolve(s: RemoteShell): void; reject(e: Error): void }>();
  private readonly sftpOpening = new Map<string, { resolve(s: RemoteSftp): void; reject(e: Error): void }>();
  private readonly sftpWaiting = new Map<string, { sftp: number; resolve(m: SftpResultMsg): void; reject(e: Error): void }>();
  private readonly sftps = new Map<number, { ended: string | null }>();
  private refSeq = 0;

  constructor(private readonly port: LinkPort) {}

  private send(m: { readonly type: string; readonly [key: string]: unknown }): boolean {
    return this.port.send(m);
  }

  onSession(m: SessionMsg): void {
    switch (m.type) {
      case "shell_opened": {
        const w = this.takeOpening(m.ref);
        if (!w) this.send({ type: "shell_close", shell: m.shell });
        else w.resolve(this.shell(m.shell));
        return;
      }
      case "shell_failed":
        this.takeOpening(m.ref)?.reject(new Error(m.reason || say("link.noTerminal")));
        return;
      case "shell_output": {
        const e = this.shells.get(String(m.shell));
        if (!e) return;
        if (e.output) e.output(m.data);
        else e.pending.push(m.data);
        return;
      }
      case "shell_close": {
        const e = this.shells.get(String(m.shell));
        this.shells.delete(String(m.shell));
        if (e) this.endShell(e, say("link.cut"));
        return;
      }
      case "sftp_opened": {
        const w = m.ref === undefined ? undefined : this.sftpOpening.get(m.ref);
        if (!w) {
          this.send({ type: "sftp_close", sftp: m.sftp });
          return;
        }
        this.sftpOpening.delete(m.ref!);
        w.resolve(this.remoteSftp(m.sftp, m.home));
        return;
      }
      case "sftp_failed": {
        const w = m.ref === undefined ? undefined : this.sftpOpening.get(m.ref);
        if (!w) return;
        this.sftpOpening.delete(m.ref!);
        w.reject(new Error(m.reason || say("link.noFiles")));
        return;
      }
      case "sftp_result": {
        const w = this.sftpWaiting.get(m.ref);
        if (!w || w.sftp !== m.sftp) return;
        this.sftpWaiting.delete(m.ref);
        w.resolve(m);
        return;
      }
      case "sftp_close":
        this.endSftp(m.sftp, say("link.filesCut"));
        return;
    }
  }

  /** Everything tied to the socket ends with it: terminals show the reason, waiting opens fail. */
  end(reason: string): void {
    for (const e of this.shells.values()) this.endShell(e, reason);
    this.shells.clear();
    for (const id of [...this.sftps.keys()]) this.endSftp(id, reason);
    const waiting = [...this.opening.values(), ...this.sftpOpening.values()];
    this.opening.clear();
    this.sftpOpening.clear();
    for (const w of waiting) w.reject(new Error(reason));
  }

  /** A terminal on `domain` with the account the server keeps. */
  openShell(domain: string, cols: number, rows: number): Promise<RemoteShell> {
    return new Promise((resolve, reject) => {
      const ref = String(++this.refSeq);
      this.opening.set(ref, { resolve, reject });
      if (!this.send({ type: "shell_open", domain, cols, rows, ref })) {
        this.opening.delete(ref);
        reject(new Error(NO_LINK()));
      }
    });
  }

  /** A files pane on `domain` with the account the server keeps. */
  openSftp(domain: string): Promise<RemoteSftp> {
    return new Promise((resolve, reject) => {
      const ref = String(++this.refSeq);
      this.sftpOpening.set(ref, { resolve, reject });
      if (!this.send({ type: "sftp_open", domain, ref })) {
        this.sftpOpening.delete(ref);
        reject(new Error(NO_LINK()));
      }
    });
  }

  private remoteSftp(id: number, home: string): RemoteSftp {
    const state = { ended: null as string | null };
    this.sftps.set(id, state);
    return {
      home,
      op: (req: SftpRequest) =>
        new Promise<SftpResultMsg>((resolve, reject) => {
          if (state.ended !== null) return reject(new Error(state.ended));
          const ref = String(++this.refSeq);
          this.sftpWaiting.set(ref, { sftp: id, resolve, reject });
          if (!this.send({ type: "sftp_op", sftp: id, ref, req })) {
            this.sftpWaiting.delete(ref);
            reject(new Error(say("link.serverCut")));
          }
        }),
      close: () => {
        if (state.ended !== null) return;
        this.endSftp(id, say("link.filesClosed"));
        this.send({ type: "sftp_close", sftp: id });
      },
    };
  }

  /** An SFTP session is over: its waiting operations fail with the reason. */
  private endSftp(id: number, reason: string): void {
    const s = this.sftps.get(id);
    if (s) s.ended = reason;
    this.sftps.delete(id);
    for (const [ref, w] of this.sftpWaiting) {
      if (w.sftp !== id) continue;
      this.sftpWaiting.delete(ref);
      w.reject(new Error(reason));
    }
  }

  /** The waiting open an answer is for: by its `ref`, or the oldest when the server echoed none. */
  private takeOpening(ref: string | undefined) {
    const key = ref !== undefined && this.opening.has(ref) ? ref : this.opening.keys().next().value;
    if (key === undefined) return undefined;
    const w = this.opening.get(key);
    this.opening.delete(key);
    return w;
  }

  private shell(id: number): RemoteShell {
    const key = String(id);
    const e: ShellEntry = { output: null, exit: null, pending: [], ended: null };
    this.shells.set(key, e);
    return {
      write: (data) => {
        if (this.shells.get(key) === e) this.send({ type: "shell_input", shell: id, data });
      },
      resize: (cols, rows) => {
        if (this.shells.get(key) === e) this.send({ type: "shell_resize", shell: id, cols, rows });
      },
      close: () => {
        if (this.shells.get(key) !== e) return;
        this.shells.delete(key);
        this.send({ type: "shell_close", shell: id });
      },
      onOutput: (cb) => {
        e.output = cb;
        for (const d of e.pending.splice(0)) cb(d);
      },
      onExit: (cb) => {
        e.exit = cb;
        if (e.ended !== null) cb(e.ended);
      },
    };
  }

  private endShell(e: ShellEntry, message: string): void {
    if (e.ended !== null) return;
    if (e.output) for (const d of e.pending.splice(0)) e.output(d);
    e.ended = message;
    e.exit?.(message);
  }
}

export class DomainLink implements LinkExtension {
  private source: LinkSource | null = null;
  private readonly sessions = new Map<LinkPort, ServerSessions>();

  constructor(
    /** Null when the server may have this PC open `host:port` for `domain`, otherwise why not. */
    private readonly checkOpen: (domain: string, host: unknown, port: unknown) => string | null,
    private readonly ask: LinkQuestions,
    /** The connection to a pinned `host:port` of `domain` (checked first). */
    private readonly dial: (domain: string, host: string, port: number) => Promise<Duplex> = tcpDial,
  ) {}

  /** Where a terminal or a files pane is opened — given up front, since one may be before the server has sent anything. */
  useLink(source: LinkSource): void {
    this.source = source;
  }

  private on(link: LinkPort): ServerSessions {
    let s = this.sessions.get(link);
    if (!s) this.sessions.set(link, (s = new ServerSessions(link)));
    return s;
  }

  open(domain: string, host: string, port: number): DomainOpen | null {
    const refused = this.checkOpen(domain, host, port);
    if (refused) return { refused };
    return { dial: () => this.dial(domain, host, port) };
  }

  onMessage(raw: ExtensionMessage, link: LinkPort): boolean {
    const q = parseDomainMessage(raw);
    if (q) {
      switch (q.type) {
        case "hostkey_confirm":
          void this.ask.hostKey(q).then(
            (accept) => link.send({ type: "hostkey_answer", id: q.id, accept }),
            () => link.send({ type: "hostkey_answer", id: q.id, accept: false }),
          );
          return true;
        case "prompt":
          void this.ask.prompt(q).then(
            (answers) => link.send({ type: "prompt_answer", id: q.id, answers: answers ?? [] }),
            () => link.send({ type: "prompt_answer", id: q.id, answers: [] }),
          );
          return true;
      }
    }
    const m = parseSessionMessage(raw);
    if (!m) return false;
    this.on(link).onSession(m);
    return true;
  }

  onDown(reason: string, why: LinkDown, link: LinkPort): void {
    const over = why === "stopped" ? [...this.sessions] : [...this.sessions].filter(([port]) => port === link);
    for (const [port, s] of over) {
      this.sessions.delete(port);
      s.end(reason);
    }
  }

  // ---- what the person asks of the server over the link ----

  /** A terminal on `domain` with the account the server keeps. */
  async openShell(domain: string, cols: number, rows: number): Promise<RemoteShell> {
    return this.newest().openShell(domain, cols, rows);
  }

  /** A files pane on `domain` with the account the server keeps. */
  async openSftp(domain: string): Promise<RemoteSftp> {
    return this.newest().openSftp(domain);
  }

  private newest(): ServerSessions {
    const port = this.source?.newest();
    if (!port?.isReady()) throw new Error(NO_LINK());
    return this.on(port);
  }
}
