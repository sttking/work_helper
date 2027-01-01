// boundary — a connection waits for its certificate, and so for the person's step-up, before it reaches the host: an sshd ends
// a connection that has not signed in within its LoginGraceTime, two minutes by default.
import { mkdtempSync, rmSync } from "node:fs";
import net, { type AddressInfo } from "node:net";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { afterEach, expect, it, vi } from "vitest";
import { Server } from "ssh2";
import { hostKey } from "./support/hostKey";

const dir = mkdtempSync(join(tmpdir(), "hop-order-"));
vi.mock("electron", () => ({ app: { getPath: () => dir } }));
vi.mock("../src/main/message", () => ({ showMessage: async () => 0 }));
const { KnownHosts } = await import("../src/main/hosts/knownHosts");
const { ChangedKeys } = await import("../src/main/hosts/changedKeys");
const { connectChain } = await import("../src/main/hosts/hosts");

const servers: Server[] = [];
afterEach(() => {
  for (const s of servers.splice(0)) s.close();
  rmSync(dir, { recursive: true, force: true });
});

it("the host behind a jump is reached only after the person has approved", async () => {
  const order: string[] = [];
  const sshd = async (name: string) => {
    const srv = new Server({ hostKeys: [hostKey()] }, (c) => {
      order.push(`${name} reached`);
      c.on("authentication", (ctx) => ctx.accept());
      c.on("tcpip", (accept, _reject, info) => {
        const ch = accept();
        const s = net.connect(info.destPort, info.destIP);
        s.on("error", () => ch.close());
        ch.pipe(s).pipe(ch);
      });
      c.on("error", () => undefined);
    });
    await new Promise<void>((r) => srv.listen(0, "127.0.0.1", () => r()));
    servers.push(srv);
    return (srv.address() as AddressInfo).port;
  };
  const hops = [
    { host: "127.0.0.1", port: await sshd("jump"), user: "jump" },
    { host: "127.0.0.1", port: await sshd("box"), user: "user1", stepUp: true },
  ];
  const session = {
    auth: async (_c: unknown, username: string, stepUp: boolean) => {
      if (stepUp) await new Promise((r) => setTimeout(r, 50));
      order.push(`${username} approved`);
      return [{ type: "none", username }];
    },
  } as never;
  const known = new KnownHosts();
  const chain = await connectChain("box", hops, session, known, new ChangedKeys(known, async () => 0, () => undefined));
  chain.close();
  expect(order).toEqual(["jump approved", "jump reached", "user1 approved", "box reached"]);
});
