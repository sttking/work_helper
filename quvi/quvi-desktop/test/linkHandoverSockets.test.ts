import net, { type AddressInfo, type Socket } from "node:net";
import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { Front, RelayServer } from "./support/relayServer";

// Real sockets, one address in front, the server behind it replaced while the PC is in use: a remote server's command and a
// conversation's network through the PC that began on the first server go on to their end there, byte for byte, while the
// second server already reaches the PC.

const at = vi.hoisted(() => ({ origin: "" }));
vi.mock("../src/main/config", () => ({
  get SERVER_ORIGIN() {
    return at.origin;
  },
}));
const { ServerLink } = await import("../src/main/relay/link");
const { DomainLink, tcpDial } = await import("../src/main/relay/domainLink");

const a = () => servers[0]!;
const b = () => servers[1]!;
let servers: RelayServer[];
let ports: number[];
let front: Front;
let inside: net.Server;
let insidePort: number;
let insideSockets: Socket[];
let link: InstanceType<typeof ServerLink>;
const downs: string[] = [];

beforeEach(async () => {
  servers = [new RelayServer("a"), new RelayServer("b")];
  ports = await Promise.all(servers.map((s) => s.listen()));
  front = new Front();
  at.origin = `http://127.0.0.1:${await front.listen()}`;
  front.to = ports[0]!;
  // What only the PC reaches: it answers each line in capitals.
  insideSockets = [];
  inside = net.createServer((s) => {
    insideSockets.push(s);
    s.on("error", () => undefined);
    s.on("data", (d) => s.write(d.toString().toUpperCase()));
  });
  await new Promise<void>((r) => inside.listen(0, "127.0.0.1", r));
  insidePort = (inside.address() as AddressInfo).port;
  downs.length = 0;
  const domain = new DomainLink(() => null, { hostKey: async () => false, prompt: async () => null });
  link = new ServerLink({ sessionCookie: async () => "c" } as never, "pc1", "1.0.0", {
    netDial: (_tag, host, port) => tcpDial("", host, port),
    extensions: [domain],
  });
  link.onDown((why) => downs.push(why));
  link.start();
  await vi.waitFor(() => expect(link.isReady()).toBe(true));
});
afterEach(() => {
  link.stop();
  for (const s of servers) s.stop();
  front.stop();
  for (const s of insideSockets) s.destroy();
  inside.close();
});

const openNet = (channel: number) => ({ type: "open", channel, domain: "", host: "127.0.0.1", port: insidePort, net: { session: "s1", title: null, from: "sandbox" } });
const opened = (channel: number) => (m: Record<string, unknown>) => m["type"] === "opened" && m["channel"] === channel;

it("★ the network through the PC: a connection of the first server carries on across the replacement, and the second opens its own", async () => {
  const first = a().apps[0]!;
  first.say(openNet(1));
  await first.until(() => first.got.some(opened(1)));

  // Bytes go both ways all the while.
  let sent = "";
  let n = 0;
  const pump = setInterval(() => {
    const line = `line ${n++}\n`;
    sent += line;
    first.data(1, line);
  }, 1);
  try {
    await first.until(() => first.text(1).includes("LINE 5\n"));
    a().drain();
    front.to = ports[1]!;
    await vi.waitFor(() => expect(b().apps[0]?.hello).toMatchObject({ beside: true }));
    const second = b().apps[0]!;
    second.say(openNet(1)); // the same channel number, another server's
    await second.until(() => second.got.some(opened(1)));
    second.data(1, "new turn\n");
    await second.until(() => second.text(1) === "NEW TURN\n");
    const since = n;
    await first.until(() => first.text(1).includes(`LINE ${since + 20}\n`));
  } finally {
    clearInterval(pump);
  }
  await first.until(() => first.text(1).length === sent.length);
  expect(first.text(1)).toBe(sent.toUpperCase());
  expect(first.got.some((m) => m["type"] === "close")).toBe(false);

  a().stop();
  await first.until(() => !first.open);
  const second = b().apps[0]!;
  second.data(1, "after\n");
  await second.until(() => second.text(1) === "NEW TURN\nAFTER\n");
  expect(downs).toEqual([]);
});

it("★ a remote server's command the first server runs over the PC ends there, and one approved for the second runs there", async () => {
  const first = a().apps[0]!;
  expect(link.runCall("c1", "a")).toBe(true);
  await first.until(() => first.got.some((m) => m["relayCallId"] === "c1"));
  first.say({ type: "open", channel: 9, domain: "acme", host: "127.0.0.1", port: insidePort });
  await first.until(() => first.got.some(opened(9)));
  a().drain();
  front.to = ports[1]!;
  await vi.waitFor(() => expect(b().apps[0]?.hello).toBeTruthy());

  // The session of a turn of the first server asks for one more connection, after the notice.
  first.say({ type: "open", channel: 10, domain: "acme", host: "127.0.0.1", port: insidePort });
  await first.until(() => first.got.some(opened(10)));
  first.data(9, "still running");
  await first.until(() => first.text(9) === "STILL RUNNING");
  const second = b().apps[0]!;
  await vi.waitFor(() => expect(link.runCall("c2", "b")).toBe(true));
  await second.until(() => second.got.some((m) => m["relayCallId"] === "c2"));
  link.runCall("c3", "a");
  await first.until(() => first.got.some((m) => m["relayCallId"] === "c3"));
  expect(downs).toEqual([]);
});

it("while the address still leads to the server being replaced, what runs over the first socket goes on", async () => {
  const first = a().apps[0]!;
  first.say(openNet(1));
  await first.until(() => first.got.some(opened(1)));
  a().drain();
  await vi.waitFor(() => expect(a().apps).toHaveLength(2));
  const again = a().apps[1]!;
  await again.until(() => !again.open);
  first.data(1, "x");
  await first.until(() => first.text(1) === "X");
  expect(first.open && link.isReady()).toBe(true);
});
