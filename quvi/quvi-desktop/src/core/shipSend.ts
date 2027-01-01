// A delivery (`ship_send`) as the app reads it: the call checked before anything is shown or fetched, the job kept beside
// the package on this PC for a later send from the tray, the judgement (always asked, never remembered), and the words
// its windows show. Pure — no Electron.
import type { CommandJudgement } from "@contracts/remote";
import type { ShipSendArgs } from "@contracts/ship";
import { formatBytes } from "./format";
import type { CallJudge } from "./ownJudgement";
import { checkBasename } from "./remotePath";
import type { QuringTarget } from "./target";
import { visible } from "./visible";
import { dateTime, say } from "./i18n";

/** One delivery, as far as this PC needs it — kept as `job.json` beside the package. */
export interface ShipJob {
  /** The call's id — also the name of the folder the package is kept in. */
  id: string;
  domain: string;
  target: QuringTarget;
  conversation: { id: string; title: string };
  /** `sha256` lower-case. */
  args: ShipSendArgs;
}

export interface LocalShip {
  job: ShipJob;
  /** The package is whole on disk and its sha256 matched. */
  verified: boolean;
}

/** A pending call as read here (main/relay/callKinds.ts `PendingCall`). */
export interface ShipCallView {
  id: string;
  domain: string;
  target?: unknown;
  conversation?: { id: string | number; title: string | null } | null;
  args: unknown;
}

// The id names a folder on this PC: nothing that could climb out of it.
const CALL_ID = /^[A-Za-z0-9_-]{1,64}$/;
const SHA256 = /^[0-9a-fA-F]{64}$/;
const TAG_MAX = 200;

const isObject = (v: unknown): v is Record<string, unknown> => v !== null && typeof v === "object" && !Array.isArray(v);

/** The call's `args`, checked; throws, in words for the agent, on anything else. */
export function parseShipArgs(raw: unknown): ShipSendArgs {
  if (!isObject(raw)) throw new Error(say("ship.noArgs"));
  const { name, size, sha256, tag } = raw;
  if (typeof name !== "string") throw new Error(say("ship.noName"));
  checkBasename(name);
  if (typeof size !== "number" || !Number.isSafeInteger(size) || size < 0) throw new Error(say("ship.badSize", { size: JSON.stringify(size) }));
  if (typeof sha256 !== "string" || !SHA256.test(sha256)) throw new Error(say("ship.badHash"));
  if (tag !== undefined && tag !== null && (typeof tag !== "string" || tag.length > TAG_MAX)) throw new Error(say("ship.badTag"));
  return { name, size, sha256: sha256.toLowerCase(), ...(typeof tag === "string" && tag.trim() !== "" ? { tag: tag.trim() } : {}) };
}

function parseTarget(raw: unknown, domain: string): QuringTarget {
  if (!isObject(raw) || typeof raw["host"] !== "string" || raw["host"].trim() === "") {
    throw new Error(say("ship.noTarget", { domain }));
  }
  const dir = raw["dir"];
  if (typeof dir !== "string" || dir.trim() === "") throw new Error(say("ship.noDirectory", { domain }));
  const jump = raw["jumpHost"];
  if (jump !== undefined && jump !== null && typeof jump !== "string") throw new Error(say("ship.badJump", { domain }));
  return { host: raw["host"], dir, jumpHost: typeof jump === "string" && jump.trim() !== "" ? jump : null };
}

/** The delivery a pending `ship_send` asks for; throws, in words for the agent, when the call is malformed. */
export function shipJobOf(c: ShipCallView): ShipJob {
  if (!CALL_ID.test(c.id)) throw new Error(say("ship.badId", { id: JSON.stringify(c.id) }));
  if (typeof c.domain !== "string" || c.domain.trim() === "") throw new Error(say("ship.noDomain"));
  return {
    id: c.id,
    domain: c.domain,
    target: parseTarget(c.target, c.domain),
    conversation: { id: String(c.conversation?.id ?? ""), title: c.conversation?.title ?? "" },
    args: parseShipArgs(c.args),
  };
}

/** A `job.json` read back — checked as a call is, since a file on disk is not trusted more; null when it is not one. */
export function localShipOf(raw: unknown): LocalShip | null {
  if (!isObject(raw) || !isObject(raw["job"])) return null;
  const j = raw["job"];
  const conversation = isObject(j["conversation"]) ? j["conversation"] : {};
  try {
    const job = shipJobOf({
      id: String(j["id"] ?? ""),
      domain: String(j["domain"] ?? ""),
      target: j["target"],
      conversation: { id: String(conversation["id"] ?? ""), title: typeof conversation["title"] === "string" ? conversation["title"] : null },
      args: j["args"],
    });
    return { job, verified: raw["verified"] === true };
  } catch {
    return null;
  }
}

/** A delivery is asked every time, in the app's own window, and never remembered. */
export const SHIP_JUDGE: CallJudge = {
  judge: (): CommandJudgement => ({ verdict: "ask", reasons: [] }),
  rememberable: () => null,
};

/** `<tag or name> 패키지(<size>)`. */
export function shipWhat(a: ShipSendArgs): string {
  return say("ship.what", { tag: visible(a.tag ?? a.name), size: formatBytes(a.size) });
}

/** A tray row for a package downloaded and checked here. */
export function shipLabel(job: ShipJob): string {
  return `${job.domain} ${visible(job.args.tag ?? job.args.name)} (${formatBytes(job.args.size)})`;
}

/** The approval window's rows for a domain whose account quring keeps — `where` is the pinned address in words. */
export function shipApprovalRows(job: ShipJob, where: string, expiresAt: string): [string, string][] {
  return [
    [say("common.domain"), job.domain],
    [say("common.target"), where],
    [say("remote.directory"), visible(job.target.dir)],
    [say("ship.package"), `${visible(job.args.name)} (${formatBytes(job.args.size)})`],
    ["sha256", job.args.sha256],
    [say("common.conversation"), visible(job.conversation.title)],
    [say("common.expires"), dateTime(expiresAt)],
  ];
}
