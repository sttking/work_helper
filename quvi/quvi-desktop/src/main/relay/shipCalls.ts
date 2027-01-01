// The shell's own call kind for a delivery: `ship_send`, created by a registered server (the deployer's packager), as a
// `CallHandler` (./callKinds.ts). It is asked every time and never remembered (core/shipSend.ts `SHIP_JUDGE`):
//  - a `key` domain has the app's own confirm window instead of the approval window (`owns`): the app downloads the
//    package from quring's own origin and uploads it as the person's own account (./ship.ts);
//  - a `password` domain (quring keeps the account) is asked in the approval window, and after the decision quring fetches
//    the package and uploads it over this PC (`run` only tells it to go on, `{ handed }`) — nothing is downloaded here.
import { SHIP_RELAY_CAP, SHIP_SEND_TOOL } from "@contracts/ship";
import { errorText } from "../../core/format";
import { describeServerPin, endpointsFromQuring } from "../../core/serverPin";
import { SHIP_JUDGE, shipApprovalRows, shipJobOf } from "../../core/shipSend";
import { visible } from "../../core/visible";
import { type CallHandler, type PendingCall, type Prepared, Refused, type RunOutcome } from "./callKinds";
import type { CallRunner } from "./link";
import type { ShipRunner } from "./ship";
import { ensureServerPinned, type ServerPinStore } from "./serverPinning";
import { say } from "../../core/i18n";

const SERVER_ACCOUNT = (): string => say("relay.serverAccount");
const shipServerNote = () =>
  say("ship.serverNote");

export interface ShipCallsDeps {
  ship: ShipRunner;
  serverPins: ServerPinStore;
  /** The relay link, for a `password` domain: whether it is up, and telling the server to run an approved call. */
  link: CallRunner;
  /** [터미널] of the approval window: the domain's tab in 서버's work space. */
  openTerminal(domain: string): void;
}

export function shipCalls(d: ShipCallsDeps): CallHandler {
  async function prepareServer(c: PendingCall): Promise<Prepared> {
    const job = shipJobOf(c);
    if (!d.link.isReady()) throw new Refused(say("ship.noRelay"));
    let endpoints;
    try {
      endpoints = endpointsFromQuring(job.target);
    } catch (e) {
      throw new Refused(say("relay.targetUnread", { domain: job.domain, error: errorText(e) }));
    }
    // The addresses this PC will relay the session to (core/serverPin.ts checkOpen): followed as the server states them now.
    const pin = await ensureServerPinned(d.serverPins, job.domain, endpoints, job.target.dir.trim() || null);
    return {
      approval: {
        heading: say("ship.wants", { domain: job.domain }),
        rows: shipApprovalRows(job, `${describeServerPin(pin)} · ${SERVER_ACCOUNT()}`, c.expiresAt),
        accept: say("ship.send"),
        reject: say("common.reject"),
        terminal: true,
        note: shipServerNote(),
      },
      label: say("ship.label", { name: visible(job.args.name) }),
    };
  }

  return {
    ...SHIP_JUDGE,
    caps: [SHIP_RELAY_CAP],
    claims: (c) => c.tool === SHIP_SEND_TOOL,

    owns: (c) => c.auth !== "password",
    own: (c, io) => d.ship.agentSend(c, io),

    prepare: async (c) => {
      if (c.auth !== "password") throw new Refused(say("ship.notWindowed"));
      return prepareServer(c);
    },

    run: async (c: PendingCall): Promise<RunOutcome> => {
      // quring fetches the package and uploads it with the account it keeps, over this PC, and reports the stages itself.
      if (!d.link.runCall(c.id, c.instance)) return { ok: false, error: say("ship.approvedCut") };
      return { handed: true };
    },

    action: (name, c) => {
      if (name === "terminal") d.openTerminal(c.domain);
    },
  };
}
