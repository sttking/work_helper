// Port forwards of one terminal session (core/forward.ts for the spelling). They live as long as the session; the
// agent's tools never get any.
import net from "node:net";
import type { ClientChannel } from "ssh2";
import { describeForward, type ForwardSpec, parseSocksConnect, parseSocksGreeting, socksReply, type TunnelForward } from "../../core/forward";
import type { Connection } from "./ssh";
import { say } from "../../core/i18n";

function join(a: net.Socket, b: ClientChannel): void {
  a.pipe(b).pipe(a);
  const close = () => {
    a.destroy();
    b.destroy();
  };
  a.on("error", close).on("close", close);
  b.on("error", close).on("close", close);
}

function forwardOut(conn: Pick<Connection, "client">, from: net.Socket, host: string, port: number): Promise<ClientChannel> {
  return new Promise((resolve, reject) =>
    conn.client.forwardOut(from.remoteAddress ?? "127.0.0.1", from.remotePort ?? 0, host, port, (err, ch) => (err ? reject(err) : resolve(ch))),
  );
}

/** The SOCKS5 server end of a dynamic forward: CONNECT only, no authentication (it listens where the person said). */
async function socksSession(conn: Pick<Connection, "client">, sock: net.Socket): Promise<void> {
  let buf = Buffer.alloc(0);
  const need = <T>(parse: (b: Buffer) => (T & { length: number }) | null) =>
    new Promise<T & { length: number }>((resolve, reject) => {
      const tryParse = () => {
        try {
          const r = parse(buf);
          if (!r) return;
          sock.off("data", onData);
          buf = buf.subarray(r.length);
          resolve(r);
        } catch (e) {
          sock.off("data", onData);
          reject(e);
        }
      };
      const onData = (d: Buffer) => {
        buf = Buffer.concat([buf, d]);
        tryParse();
      };
      sock.on("data", onData);
      tryParse();
    });
  try {
    const hello = await need(parseSocksGreeting);
    if (!hello.noAuth) {
      sock.end(Buffer.from([0x05, 0xff]));
      return;
    }
    sock.write(Buffer.from([0x05, 0x00]));
    const req = await need(parseSocksConnect);
    sock.pause();
    let ch: ClientChannel;
    try {
      ch = await forwardOut(conn, sock, req.host, req.port);
    } catch {
      sock.end(socksReply(0x01));
      return;
    }
    sock.write(socksReply(0x00));
    if (buf.length > 0) ch.write(buf);
    join(sock, ch);
    sock.resume();
  } catch {
    sock.end(socksReply(0x07));
  }
}

export interface ActiveForward {
  id: number;
  label: string;
}

export class Forwards {
  private seq = 0;
  private readonly servers = new Map<number, net.Server>();
  private readonly remote = new Map<number, { spec: TunnelForward; boundPort: number }>();
  private readonly labels = new Map<number, string>();

  constructor(private readonly conn: Pick<Connection, "client">) {
    conn.client.on("tcp connection", (info, accept, reject) => {
      const hit = [...this.remote.values()].find((r) => r.boundPort === info.destPort);
      if (!hit) return reject();
      const local = net.connect({ host: hit.spec.host, port: hit.spec.port });
      local.once("connect", () => join(local, accept()));
      local.once("error", () => reject());
    });
  }

  async add(spec: ForwardSpec): Promise<ActiveForward> {
    const id = ++this.seq;
    if (spec.kind === "remote") {
      const bound = await new Promise<number>((resolve, reject) =>
        this.conn.client.forwardIn(spec.bindHost, spec.bindPort, (err, p) => (err ? reject(new Error(say("forward.remote", { error: err.message }))) : resolve(p || spec.bindPort))),
      );
      this.remote.set(id, { spec, boundPort: bound });
      const label = describeForward({ ...spec, bindPort: bound });
      this.labels.set(id, label);
      return { id, label };
    }
    const server = net.createServer((sock) => {
      if (spec.kind === "dynamic") void socksSession(this.conn, sock);
      else
        forwardOut(this.conn, sock, spec.host, spec.port).then(
          (ch) => join(sock, ch),
          () => sock.destroy(),
        );
    });
    await new Promise<void>((resolve, reject) => {
      server.once("error", (e) => reject(new Error(`${spec.bindHost}:${spec.bindPort}: ${e.message}`)));
      server.listen(spec.bindPort, spec.bindHost, resolve);
    });
    this.servers.set(id, server);
    const label = describeForward(spec);
    this.labels.set(id, label);
    return { id, label };
  }

  remove(id: number): void {
    this.servers.get(id)?.close();
    this.servers.delete(id);
    const r = this.remote.get(id);
    if (r) this.conn.client.unforwardIn(r.spec.bindHost, r.boundPort);
    this.remote.delete(id);
    this.labels.delete(id);
  }

  list(): ActiveForward[] {
    return [...this.labels].map(([id, label]) => ({ id, label }));
  }

  closeAll(): void {
    for (const s of this.servers.values()) s.close();
    this.servers.clear();
    this.remote.clear();
    this.labels.clear();
  }
}
