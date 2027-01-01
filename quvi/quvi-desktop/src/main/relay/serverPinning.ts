// The addresses this PC relays a domain's session to, when quring keeps its account (`auth: "password"`): the target
// host:port and the jump hosts as the domain's managers set them in quring — followed when they change (ADR v3hq8d), with
// no registration on the PC. The relay opens nothing else (core/serverPin.ts checkOpen). No account is asked for or kept.
import type { HostPort, ServerPin } from "../../core/serverPin";
import { sameEndpoints } from "../../core/serverPin";
import type { PinStore } from "../pinStore";
import { Refused } from "./callKinds";
import { say } from "../../core/i18n";

export type ServerPinStore = PinStore<ServerPin>;

export async function ensureServerPinned(store: ServerPinStore, domain: string, fromQuring: HostPort[], dir: string | null): Promise<ServerPin> {
  const pin = store.get(domain);
  if (fromQuring.length === 0) {
    if (pin) return pin;
    throw new Refused(say("pinning.noAddress", { domain }));
  }
  if (pin && sameEndpoints(fromQuring, pin.endpoints) && pin.dir === dir) return pin;
  const next: ServerPin = { domain, endpoints: fromQuring, dir, pinnedAt: new Date().toISOString() };
  if (store.available()) store.put(next);
  return next;
}
