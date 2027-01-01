// A server that drops the SFTP channel must not take the app down. ssh2 fails every request still waiting when the channel
// closes, and a read stream reports that on itself as `error`: an `error` nobody listens for is an uncaught exception, which
// the app shows as an error window. These tests run a real ssh2 server that closes the channel while a request is waiting.
import { EventEmitter } from "node:events";
import { Client, Server, utils, type SFTPWrapper } from "ssh2";
import { afterEach, describe, expect, it, vi } from "vitest";
import { runRemote } from "../src/main/relay/remoteRun";
import { openSftp } from "../src/main/relay/ssh";
import { planRemote } from "../src/core/remoteTools";
import { hostKey } from "./support/hostKey";

vi.mock("../src/main/message", () => ({ showMessage: vi.fn() }));

const { STATUS_CODE } = utils.sftp;

/** A server with one directory `/srv` and a file of four bytes whose handle's close is never answered: the channel closes instead. */
function dropOnClose(): Promise<{ port: number; stop(): void }> {
  const server = new Server({ hostKeys: [hostKey()] }, (conn) => {
    conn.on("error", () => undefined);
    conn.on("authentication", (ctx) => ctx.accept());
    conn.on("ready", () =>
      conn.on("session", (accept) =>
        accept().on("sftp", (acceptSftp) => {
          const sftp = acceptSftp();
          let served = false;
          sftp.on("REALPATH", (id, p) => sftp.name(id, [{ filename: p, longname: p, attrs: {} as never }]));
          sftp.on("STAT", (id, p) => sftp.attrs(id, { mode: p === "/srv" ? 0o40755 : 0o100644, size: 4, uid: 0, gid: 0, atime: 0, mtime: 0 }));
          sftp.on("OPEN", (id) => sftp.handle(id, Buffer.from("h")));
          sftp.on("READ", (id) => {
            if (served) return sftp.status(id, STATUS_CODE.EOF);
            served = true;
            sftp.data(id, Buffer.from("abcd"));
          });
          sftp.on("CLOSE", () => setTimeout(() => sftp.end(), 20));
        }),
      ),
    );
  });
  return new Promise((resolve) => server.listen(0, "127.0.0.1", () => resolve({ port: (server.address() as { port: number }).port, stop: () => server.close() })));
}

const uncaught: string[] = [];
const onUncaught = (e: Error) => uncaught.push(e.message);
const onUnhandled = (e: unknown) => uncaught.push(`unhandled: ${e instanceof Error ? e.message : e}`);

afterEach(() => {
  process.off("uncaughtException", onUncaught);
  process.off("unhandledRejection", onUnhandled);
  uncaught.length = 0;
});

describe("an SFTP channel the server drops", () => {
  it("leaves no uncaught error when it closes while a pulled file's handle is being closed", async () => {
    const { port, stop } = await dropOnClose();
    // Vitest itself listens for these, so ours are added beside it and read from the list.
    process.on("uncaughtException", onUncaught);
    process.on("unhandledRejection", onUnhandled);
    const client = new Client();
    await new Promise<void>((ok, bad) => client.on("ready", ok).on("error", bad).connect({ host: "127.0.0.1", port, username: "u", password: "p" }));
    try {
      const done = await runRemote(client, planRemote("remote_pull", { alias: "n", dir: "/srv", path: "/srv/a.log" }), { content: async () => Buffer.alloc(0) });
      expect(done).toEqual({ ok: true, contentBase64: Buffer.from("abcd").toString("base64") });
      await new Promise((r) => setTimeout(r, 300));
      expect(uncaught).toEqual([]);
    } finally {
      client.end();
      stop();
    }
  });

  it("keeps a listener on the SFTP channel itself, which ssh2 emits `error` on for a broken protocol", async () => {
    const channel = new EventEmitter();
    const opened = await openSftp({ sftp: (cb: (e: null, s: SFTPWrapper) => void) => cb(null, channel as unknown as SFTPWrapper) } as unknown as Client);
    expect(() => opened.emit("error", new Error("bad packet"))).not.toThrow();
  });
});
