// A `key` domain's connection on this device: the domain's settings as its managers wrote them in quring, on the route
// control-plane declares — read again for each connection and followed when they change (ADR v3hq8d). Nothing is
// registered by the person and nothing waits for the tray's "등록된 대상 지우기". What the device keeps is each host's
// confirmed host key and a pin's connection options (core/followPin.ts). Every endpoint logs in with a one-off key and a
// short certificate (ADR d0aw9x); the copy stores no credential.
import { followPin, sameConnection } from "../../core/followPin";
import type { KeyRoute } from "../../core/reach";
import type { PinnedTarget, QuringTarget } from "../../core/target";
import type { PinStore } from "../pinStore";
import { Refused } from "./callKinds";
import { say } from "../../core/i18n";

/** What a pin needs from the rest of the app: control-plane's route for the person. */
export interface KeyRoutes {
  /**
   * `keyRouteOf` of the domain's reach row in the customer domains (`SSH_DOMAINS_PATH`); undefined while quring's answer is not known.
   * `cachedOnly` answers from what was read already (quring may be out of reach — a full-tunnel VPN). Throws on a
   * malformed row.
   */
  routeOf(domain: string, cachedOnly?: boolean): Promise<KeyRoute | undefined>;
}

/**
 * The domain's connection as quring and control-plane state it now, kept on the device for when quring is out of reach.
 * `fromQuring` null (or the route not known): the device's last copy.
 */
export async function ensurePinned(
  pins: PinStore<PinnedTarget>,
  domain: string,
  fromQuring: QuringTarget | null,
  routes: KeyRoutes,
  cachedOnly = false,
): Promise<PinnedTarget> {
  let route: KeyRoute | undefined;
  try {
    route = await routes.routeOf(domain, cachedOnly);
  } catch (e) {
    throw new Refused(say("pinning.unreadable", { domain, error: e instanceof Error ? e.message : e }));
  }
  const pin = pins.get(domain);
  // quring out of reach (a full-tunnel VPN): the copy this device made the last time it could read the settings.
  if (!fromQuring || !route) {
    if (pin) return pin;
    if (!route) throw new Refused(say("pinning.noRoute", { domain }));
    throw new Refused(say("pinning.noDomain", { domain }));
  }
  let next: PinnedTarget;
  try {
    next = followPin(domain, fromQuring, route, pin);
  } catch (e) {
    throw new Refused(e instanceof Error ? e.message : String(e));
  }
  if (pin && sameConnection(pin, next)) return pin;
  if (pins.available()) pins.put(next);
  return next;
}



