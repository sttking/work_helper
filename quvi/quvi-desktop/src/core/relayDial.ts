// How this PC opens a pinned address of a `password` domain when quring's session asks for it (`open` on the relay
// socket; ADR r7xk2p, control-plane adr/dwva1j). The SSH session to the customer runs on quring with the account it keeps;
// this PC carries the bytes, and only to an address pinned for the domain (core/serverPin.ts checkOpen, before this):
//   - `customer_vpn` (or no jump row): a TCP connection from this PC;
//   - `jump`: quring holds no key to the jump VM, so this PC enters it as the person — the jump account, with this
//     connection's one-off key and the person's certificate, so the jump VM's own line for that person (its
//     `permitopen`) applies — and forwards to the address control-plane opened there, which must be the one asked for.
//     The jump VM's address and account come from the person's reach row in quring's answer, never from the request.
import type { Duplex } from "node:stream";
import type { Client, ClientChannel } from "ssh2";
import { describeTargets, jumpOpens, type Hop, type KeyRoute } from "./reach";
import { normalizeHost } from "./serverPin";
import { say } from "./i18n";

export type RelayRoute = { route: "direct" } | { route: "jump"; jump: Hop };

/** Which way `host:port` of a domain whose route is `route` is opened; throws, in words, when it may not be. */
export function relayRoute(route: KeyRoute | undefined, host: string, port: number): RelayRoute {
  if (route === undefined) throw new Error(say("relay.noRoute"));
  if (route.route === "direct") return { route: "direct" };
  const v = route.via;
  if (!jumpOpens(v, normalizeHost(host), port)) {
    throw new Error(say("relay.notOpened", { host, port, opened: describeTargets(v) }));
  }
  return { route: "jump", jump: { ...v.jump } };
}

/**
 * The stream to `host:port`: `direct` for a TCP connection, or — on the `jump` route — `enterJump` to log in to the jump
 * VM, then a forward to `host:port`. Closing the stream ends the jump VM session.
 */
export async function dialRelay(
  route: KeyRoute | undefined,
  host: string,
  port: number,
  direct: (host: string, port: number) => Promise<Duplex>,
  enterJump: (jump: Hop) => Promise<{ client: Client; close(): void }>,
): Promise<Duplex> {
  const how = relayRoute(route, host, port);
  if (how.route === "direct") return direct(host, port);
  const conn = await enterJump(how.jump);
  let stream: ClientChannel;
  try {
    stream = await new Promise<ClientChannel>((resolve, reject) =>
      conn.client.forwardOut("127.0.0.1", 0, host, port, (err, s) => (err ? reject(new Error(say("relay.jumpFailed", { host, port, error: err.message }))) : resolve(s))),
    );
  } catch (e) {
    conn.close();
    throw e;
  }
  stream.once("close", () => conn.close());
  return stream;
}
