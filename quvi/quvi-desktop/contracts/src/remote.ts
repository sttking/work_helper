// What the app and the server say to each other about a call relayed to this PC (`GET /relay/pending`, the decision, the
// result): the judgement a call carries, the secret slots (ADR v7sq2k), a sealed value (ADR cymb1p), and the network
// through the PC (ADR o4wn7s), and a conversation's remote servers (`remote_*`). The calls an extension relays are that
// extension's contract, not this one's.

// ---------------------------------------------------------------- command rules

/** `auto`: runs without asking. `ask`: the person approves or refuses this one call in the app. There is no deny. */
export type CommandVerdict = "auto" | "ask";

/**
 * One reason a command is asked. `part` is the text of the command that triggered it (for the app to mark), `why` the
 * person's words. `source`: `base` — quring's fixed rules; `always-ask` — a pattern the server's manager added.
 */
export interface VerdictReason {
  part: string;
  why: string;
  source: "base" | "always-ask";
  /** Set by the app alone, never by the server: `why` tells what marked a file of this PC, so it is for the person only. */
  untold?: true;
}

export interface CommandJudgement {
  verdict: CommandVerdict;
  /** Empty when `auto`. */
  reasons: VerdictReason[];
  /**
   * Why it runs at once: a pipeline of read-only commands, nothing in it on the ask list of an internal box (ADR rq4vj8),
   * or an approval the person remembered for this exact command.
   */
  autoBecause?: "read-only" | "internal" | "remembered";
}

/** What the desktop app sends to decide a call (`POST /relay/:id/decision`). */
export interface RelayDecisionInput {
  approve: boolean;
  device: string;
  /** What the person typed when refusing (or approving) — told to the conversation. At most 500 characters. */
  reason?: string;
  /** Approve, and do not ask again for this exact command on this server in this conversation. */
  remember?: boolean;
  /** Whether the app put the call to the person (false: it decided by itself). For the audit only (PCF-C6). */
  asked: boolean;
  /** It was not asked because the person had said on this PC not to be asked again for it. For the audit only. */
  remembered?: boolean;
  /** Ids of the granted places an unasked call on this PC's files runs by; empty: by none. For the audit only. */
  grants?: string[];
}

/**
 * `GET /native/command-rules` — what the deployment sets for the command rules the app judges every call by again:
 * `trustedGitOrgs`, the trusted git organisation whose repositories an internal box may clone, fetch or pull from without
 * asking, as a git host and an owner (`github.com/acme`); empty: none — every such command is asked. The deployment names
 * at most one.
 */
export interface CommandRulesSettings {
  trustedGitOrgs: string[];
}

/** `POST /relay/:id/flag` — a call that ran without asking should have been asked. */
export interface RelayFlagInput {
  note?: string;
}

// ---------------------------------------------------------------- secret slots (ADR v7sq2k)

/**
 * A secret slot's name — what the agent asks for and what the command reads as `$NAME` on the server: an upper-case
 * letter, then upper-case letters, digits and `_`, at most 64 characters.
 */
export const SECRET_NAME = /^[A-Z][A-Z0-9_]{0,63}$/;
/** The agent's description of a slot, shown to the person as the agent's words — at most this many characters. */
export const SECRET_ABOUT_MAX = 500;
/** A slot's declared prefix (`--starts-with`), checked against the value in the app — at most this many characters. */
export const SECRET_PREFIX_MAX = 64;

/**
 * The relay call a secret request makes (`GET /relay/pending`), tool `secret_request`, with no server (`domain` empty):
 * the app opens its own window for the value instead of the approval window, keeps the value in memory for the call's
 * conversation, and posts the result `{ok, length, startsWithOk}` — nothing else. A refusal is a decision with
 * `approve: false` and the person's words, as for any call.
 */
export type SecretRelayTool = "secret_request";
export interface SecretRequestArgs {
  name: string;
  about: string;
  /** null when the agent declared none. */
  startsWith: string | null;
}
/** `POST /relay/:id/result` of a `secret_request`: `startsWithOk` null when no prefix was declared. */
export interface SecretRequestResult {
  ok: boolean;
  length?: number;
  startsWithOk?: boolean | null;
  error?: string;
}

// ---------------------------------------------------------------- sealing a value (ADR cymb1p)

/**
 * The relay call a write card's [값 넣기] makes (`GET /relay/pending`), tool `seal_request`, with no server (`domain`
 * empty): the app opens its own 비밀값 넣기 window, encrypts the value on the PC to every recipient — each checked
 * against a key pinned in the app — and posts only the ciphertext. The value never leaves the PC; quring keeps the
 * ciphertext with the waiting write until it runs, is cancelled or expires.
 */
export type SealRelayTool = "seal_request";
/** One recipient, as its owner vouched for it — for `kite`, core's signature over the node and its age recipient. */
export interface SealRecipient {
  node: string;
  /** An age X25519 recipient, `age1…`. */
  recipient: string;
  /** When core recorded it — RFC 3339, part of what is signed. */
  issued_at: string;
  /** Base64 of core's ASN.1 DER ECDSA P-256 SHA-256 signature over `kite-seal-recipient/v1\n<node>\n<recipient>\n<issued_at>`. */
  signature: string;
}
export interface SealRequestArgs {
  /** Whose key vouches for the recipients — the app pins one per issuer; `kite` is the only one. */
  issuer: "kite";
  /** The waiting write the value belongs to (`work_tool_write`). */
  writeId: string;
  /** The key the value goes under — shown in the window, and the name of the card's block. */
  key: string;
  /** Where it goes, in words: for kite, the service (and the node, for a node's override). */
  target: string;
  recipients: SealRecipient[];
}
/** `POST /relay/:id/result` of a `seal_request`: the armored age ciphertext and the value's length in characters. */
export interface SealRequestResult {
  ok: boolean;
  sealed?: string;
  length?: number;
  error?: string;
}
/** A sealed value's most characters, armor included — a bound on what quring keeps, not a policy. */
export const SEALED_MAX = 64 * 1024;

// ---------------------------------------------------------------- the network through the PC

/**
 * Which addresses go through the PC while the switch is on: an IP literal in a private, shared (CGNAT) or unique-local
 * range, or a name that does not resolve to a public address where the connection starts (the sandbox, or the app
 * server for a registered MCP server) — it is resolved on the PC instead. Every other address goes direct.
 */
export const NET_VIA_PC = "private-or-unresolved" as const;

// ---------------------------------------------------------------- remote servers

/**
 * The relay calls a remote server makes (`GET /relay/pending`, kind `ship` on a customer domain, `fleet` on an internal box):
 *  - `remote_exec` `{command, dir, secrets?}` — run `command` with `dir` as its working directory (the app changes into it
 *    first). With `secrets` (names of the conversation's slots, ADR v7sq2k) the app prepends one line per name that reads
 *    it from stdin and exports it (`IFS= read -r NAME || exit; export NAME`), writes each value and a newline to the
 *    command's stdin and ends it, and replaces every occurrence of a value in stdout and stderr with `***NAME***` before
 *    it posts the result; a name it holds no value for fails the call;
 *  - `remote_pull` `{path, dir}` — read the file at `path` (already resolved against `dir`; the app refuses a path that
 *    is not inside `dir` once resolved on the host, symlinks included) and send it back as `contentBase64` in the result,
 *    at most {@link REMOTE_PULL_MAX_BYTES};
 *  - `remote_push` `{path, dir, size}` — write the bytes read from `GET /relay/:id/content` (raw octets) to `path`, under
 *    the same rule for `path`.
 * Every one carries `judgement` and is `auto` or asked like any call. `alias` is in the args for display.
 */
export type RemoteRelayTool = "remote_exec" | "remote_pull" | "remote_push";

/** 20 MB — decided 2026-11-08, the same as a chat attachment. */
export const REMOTE_PULL_MAX_BYTES = 20 * 1024 * 1024;
/** The same bound the other way. */
export const REMOTE_PUSH_MAX_BYTES = 20 * 1024 * 1024;

// ---------------------------------------------------------------- what the app can do

/**
 * The header the app sends on `GET /relay/pending` to say what it can do. An app without a capability is not listed those
 * calls — an older app would run a call without its values, its masking or its question. The shell's own: `net` (the
 * network through the PC), `secret` (the secret slot window), `seal` (the sealing window), `remote` (a remote server's
 * `remote_*` calls); the internal box's call kind adds `ask-fleet` (main/relay/fleetCalls.ts) and the delivery kind `ship`
 * (`ship_send`, ./ship.ts). An extension adds its own (`pendingHeaders`, core/relayCaps.ts).
 */
export const RELAY_CAPS_HEADER = "x-quring-relay-caps";
export const SHELL_RELAY_CAPS: readonly string[] = ["net", "secret", "seal", "remote"];

/** `POST /native/remote/stop-all` — the tray's [지금 모두 중지]: the network through the PC off in all of the person's conversations. */
export interface RemoteStopAllAnswer {
  ok: true;
  netOff: number;
}

/**
 * The network through the PC on the relay socket: the server's `open` carries `net` (and no `mcp`), with `host` and
 * `port` as the connection asked — a name is resolved on the PC. `from` says what asked: the sandbox, or the app
 * server for a registered MCP server (`mcp`) or the internal quvi-data's consent (`quvi`). The app opens it straight from the PC, never to the company VPN
 * (100.64.0.0/10 and its IPv6), loopback, link-local, a subnet of the PC's own non-tunnel interfaces or a public address,
 * and only to a host:port the person approved in the app's own window for that conversation — asked once per conversation.
 */
export interface NetOpenTag {
  session: string;
  title: string | null;
  from: "sandbox" | "mcp" | "quvi";
}
