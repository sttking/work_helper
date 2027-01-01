// A small real WebSocket server for `/native/relay`, and an address in front that leads to one of several (the front of a
// deployment that replaces its server). Only what a test needs: whole frames from the app, no extensions.
import { createHash } from "node:crypto";
import http from "node:http";
import net, { type AddressInfo, type Socket } from "node:net";
import { decodeChannelFrame, encodeChannelFrame } from "../../contracts/src/relay";

type Msg = Record<string, unknown>;

/** One app's socket, as the server holds it. */
export class AppSocket {
  readonly got: Msg[] = [];
  hello: Msg | null = null;
  open = true;
  private buf: Buffer = Buffer.alloc(0);
  private readonly bytes = new Map<number, Buffer>();
  private wake: (() => void)[] = [];

  constructor(private readonly sock: Socket) {
    sock.on("data", (d) => {
      this.buf = Buffer.concat([this.buf, d]);
      while (this.frame());
      for (const w of this.wake.splice(0)) w();
    });
    sock.on("close", () => {
      this.open = false;
      for (const w of this.wake.splice(0)) w();
    });
    sock.on("error", () => undefined);
  }

  private frame(): boolean {
    const b = this.buf;
    if (b.length < 2) return false;
    const op = b[0]! & 0x0f;
    let len = b[1]! & 0x7f;
    let at = 2;
    if (len === 126) {
      if (b.length < 4) return false;
      len = b.readUInt16BE(2);
      at = 4;
    } else if (len === 127) {
      if (b.length < 10) return false;
      len = Number(b.readBigUInt64BE(2));
      at = 10;
    }
    if (b.length < at + 4 + len) return false;
    const mask = b.subarray(at, at + 4);
    const data = Buffer.from(b.subarray(at + 4, at + 4 + len));
    for (let i = 0; i < data.length; i++) data[i]! ^= mask[i % 4]!;
    this.buf = b.subarray(at + 4 + len);
    if (op === 1) {
      const m = JSON.parse(data.toString()) as Msg;
      if (m["type"] === "hello") this.hello = m;
      this.got.push(m);
    } else if (op === 2) {
      const f = decodeChannelFrame(data)!;
      this.bytes.set(f.channel, Buffer.concat([this.bytes.get(f.channel) ?? Buffer.alloc(0), f.payload]));
    } else if (op === 8) this.sock.end();
    return true;
  }

  private write(op: number, data: Uint8Array): void {
    const head = data.length < 126 ? Buffer.from([0x80 | op, data.length]) : Buffer.from([0x80 | op, 126, data.length >> 8, data.length & 255]);
    this.sock.write(Buffer.concat([head, data]));
  }

  say(m: Msg): void {
    this.write(1, Buffer.from(JSON.stringify(m)));
  }

  data(channel: number, text: string): void {
    this.write(2, encodeChannelFrame(channel, Buffer.from(text)));
  }

  text(channel: number): string {
    return (this.bytes.get(channel) ?? Buffer.alloc(0)).toString();
  }

  /** The server stops: close with `code`, then the socket. */
  close(code: number): void {
    this.write(8, Buffer.from([code >> 8, code & 255]));
  }

  /** Waits until `done` holds — a frame or the close wakes it. */
  async until(done: () => boolean): Promise<void> {
    while (!done()) await new Promise<void>((r) => this.wake.push(r));
  }
}

export class RelayServer {
  readonly apps: AppSocket[] = [];
  draining = false;
  private readonly http = http.createServer();

  constructor(readonly instance: string | null) {
    this.http.on("upgrade", (req, sock: Socket) => {
      const accept = createHash("sha1").update(`${req.headers["sec-websocket-key"]}258EAFA5-E914-47DA-95CA-C5AB0DC85B11`).digest("base64");
      sock.write(`HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: ${accept}\r\n\r\n`);
      const app = new AppSocket(sock);
      this.apps.push(app);
      void app.until(() => app.hello !== null || !app.open).then(() => {
        app.say({ type: "ready", ...(this.instance ? { instance: this.instance } : {}) });
        if (this.draining) app.say({ type: "draining" });
      });
    });
  }

  async listen(): Promise<number> {
    await new Promise<void>((r) => this.http.listen(0, "127.0.0.1", r));
    return (this.http.address() as AddressInfo).port;
  }

  drain(): void {
    this.draining = true;
    for (const a of this.apps) if (a.open) a.say({ type: "draining" });
  }

  stop(): void {
    for (const a of this.apps) if (a.open) a.close(1012);
    this.http.close();
  }
}

/** The one address the app knows. A change of `to` moves new connections only, as a front that is reloaded does. */
export class Front {
  to = 0;
  private readonly socks = new Set<Socket>();
  private readonly server = net.createServer((s) => {
    const up = net.connect(this.to, "127.0.0.1");
    for (const x of [s, up]) {
      this.socks.add(x);
      x.on("error", () => undefined);
    }
    s.pipe(up).pipe(s);
  });

  async listen(): Promise<number> {
    await new Promise<void>((r) => this.server.listen(0, "127.0.0.1", r));
    return (this.server.address() as AddressInfo).port;
  }

  stop(): void {
    this.server.close();
    for (const s of this.socks) s.destroy();
  }
}
