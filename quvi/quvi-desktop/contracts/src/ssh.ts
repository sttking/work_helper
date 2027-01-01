// SSH for a conversation's remote servers and the person's 작업 공간: what the server tells the app about who reaches
// which SSH host and how a domain logs in, where the SSH certificate issuer is, the issuer's own wire, and the relay
// socket's messages for a domain whose account the server keeps (`password`). The app's side of each is in src/core,
// src/main/relay and src/main/workspace.

// ---------------------------------------------------------------------------------------------------------------------
// Reach — the deployment's declaration of who reaches which SSH host
// ---------------------------------------------------------------------------------------------------------------------

/**
 * How a host is reached: `vpn` (the person's own VPN to an internal box), `jump` (through the jump VM, ProxyJump only — the
 * jump account has no shell, and the target is an IPv4 literal), `customer_vpn` (through the one PC a customer gave its VPN).
 */
export type SshRoute = "vpn" | "jump" | "customer_vpn";

/** One row of a person in the reach declaration, as written. */
export interface SshReachRow {
  /** The declaration's host (project) name — a customer's is the same name as its domain. */
  host: string;
  address: string;
  port: number;
  /** null for a customer VM: its account is not the declaration's to know. */
  user: string | null;
  route: SshRoute;
  /**
   * The box's tier. `1` is a Tier-1 host: the app opens it like any other, but each connection's certificate for it needs
   * the issuer's step-up first. Absent — which should not happen — or anything but a number of 2 or more is treated as
   * Tier-1 (fail closed). An `app_key` field is tolerated on read and ignored — every host is opened with a one-off key and
   * a certificate, Tier-1 included.
   */
  tier?: number | null;
  /**
   * The jump VM: `host` is the declaration's name for it — the host its certificate is asked for (the jump leg's own, not
   * the customer domain's; absent, the domain's) — and `address`/`port`/`user` where and as whom the app logs in to it.
   */
  jump?: { host?: string; address: string; port: number; user: string } | null;
  /**
   * On the `jump` route: every address the jump VM opens for this project (its `permitopen`), in the declaration's order —
   * a project is one row however many servers it holds, and `address`/`port` are only its first SSH one. A domain on this
   * row may name any of them as its target. Absent (a declaration from before), only `address`/`port`.
   */
  targets?: { address: string; port: number; name?: string | null }[] | null;
  /** The box's agent account, as a declaration may still write it. **Not read**: a remote server logs in as `user`. */
  agent_user?: string | null;
}

/** The addresses a `jump` row's jump VM opens: its `targets`, or — from an older declaration — its `address`/`port`. */
export function jumpTargets(row: Pick<SshReachRow, "address" | "port" | "targets">): { address: string; port: number }[] {
  return Array.isArray(row.targets) && row.targets.length > 0 ? row.targets : [{ address: row.address, port: row.port }];
}

// ---------------------------------------------------------------------------------------------------------------------
// Customer domains — how a domain authenticates
// ---------------------------------------------------------------------------------------------------------------------

/**
 * How a customer domain authenticates. `key` — the customer account trusts the issuer's certificate authority (a
 * `cert-authority` line), the app connects with a one-off key and a short certificate from the issuer and nothing else (no
 * key file, agent or password of the person's), and the session runs on the person's PC. `password` — the customer's
 * account is kept on the server and the session runs there, over bytes the app relays to the pinned target: on the
 * `customer_vpn` route straight from the PC, on the `jump` route through the jump VM, which the app enters as the person
 * with its own one-off key and certificate. The server holds no key to the jump VM.
 */
export type SshAuth = "key" | "password";

/** One endpoint (host and port) — the target's or the jump host's. */
export interface SshEndpoint {
  host: string;
  port: number;
}

/** Where the app reads the customer domains (`GET`, {@link SshDomainsResponse}); the one place the path is written. */
export const SSH_DOMAINS_PATH = "/native/ssh-domains";

/** One customer domain of {@link SSH_DOMAINS_PATH}, as the signed-in person sees it. The app reads `name` and `reach`. */
export interface SshDomain {
  name: string;
  auth: SshAuth;
  /** The domain's own target setting. */
  target: { host: string; port: number; dir: string };
  /** The domain's own jump host setting (a customer-side bastion behind its VPN), or null. */
  jump: SshEndpoint | null;
  /** The signed-in person's reach row for this host (route `jump` or `customer_vpn`), or null — no reach. */
  reach: SshReachRow | null;
  /**
   * `password` only: the person reaches it, an account is kept and its route is usable now — the 작업 공간 opens its terminal
   * and files on the server's session. Absent (a server that does not run those sessions): it is not opened.
   */
  canConnect?: boolean;
  /** Why a `password` domain cannot be opened now, in words for the person; null or absent when it can (or for `key`). */
  unavailable?: string | null;
}

/** {@link SSH_DOMAINS_PATH} answer. */
export interface SshDomainsResponse {
  domains: SshDomain[];
}

// ---------------------------------------------------------------------------------------------------------------------
// The SSH certificate issuer
// ---------------------------------------------------------------------------------------------------------------------

/**
 * `GET /native/ssh-issuer` — where the deployment's SSH certificate issuer is, and the signed-in person's address, which
 * every certificate's key ID must be. `url: null`: the deployment has no issuer, and the app connects nothing that needs a
 * certificate (it says so in words).
 */
export interface SshIssuerResponse {
  url: string | null;
  email: string;
}

/**
 * Below Tier-1, how the app gets the person's ID token: the app opens `<issuer>/login?nonce=<nonce>` (its own random nonce)
 * in the system browser; the issuer's page logs the person in for its own client, with that nonce, and hands the browser on
 * to `<app>://issuer-login?nonce=<nonce>&id_token=<ID token>`. The app takes it only for a nonce it is waiting for, once,
 * and only when the token's own `nonce` claim is that nonce.
 */
export const ISSUER_LOGIN_PATH = "/login";

/**
 * `POST <issuer>/sign`. Below Tier-1 the app sends the person's unexpired ID token as `Authorization: Bearer <id_token>`.
 * For a Tier-1 host it sends no bearer: `id_token` is the identity, from the step-up the same connection just made
 * (`StepUpRequest`).
 */
export interface CertSignRequest {
  /** The one-off public key, an OpenSSH `ssh-ed25519 AAAA…` line. */
  public_key: string;
  /**
   * The login account the connection asks for: a remote server's account, the jump VM's account on that leg, or a
   * customer account. The issuer checks it against the reach declaration; the certificate names the person, not this account.
   */
  principal: string;
  /** The declaration's host name (a customer's domain name) the connection is for. */
  host: string;
  /** Tier-1 only: the step-up's ID token, whose `nonce` is the one the issuer gave for this key, principal and host. */
  id_token?: string;
}

/**
 * The issuer's answer: an OpenSSH certificate line (`ssh-ed25519-cert-v01@openssh.com AAAA…`). The app uses it only when it
 * certifies this connection's one-off key, is valid now, and its key ID is the signed-in person's address.
 */
export interface CertSignResponse {
  certificate: string;
}

/**
 * `POST <issuer>/step-up` — the first call of every Tier-1 connection, before its `/sign`. The issuer makes a single-use
 * nonce bound to this public key, principal and host.
 */
export interface StepUpRequest {
  public_key: string;
  principal: string;
  host: string;
  /** The desktop app the answer returns to (its address scheme). The issuer answers `<app>://step-up` for a name on its list. */
  app?: string;
}

/**
 * The step-up's answer. `auth_url` is the issuer's own step-up page (an `https://` address on the issuer's origin — the app
 * opens nothing else), which logs the person in and then asks a WebAuthn assertion with user verification whose challenge
 * is the nonce. The app opens it in the system browser as given. Only after the assertion does the issuer hand the browser
 * on to `<app>://step-up?nonce=<nonce>&id_token=<ID token>`, and the app sends that token with `/sign`. One step-up, one
 * certificate, one connection.
 */
export interface StepUpResponse {
  nonce: string;
  auth_url: string;
}

// ---------------------------------------------------------------------------------------------------------------------
// The relay socket, for a `password` domain (its session runs on the server, over this PC)
// ---------------------------------------------------------------------------------------------------------------------

/** The server saw a host key for the first time: may it be pinned? */
export interface HostkeyConfirmMsg {
  type: "hostkey_confirm";
  id: string;
  domain: string;
  host: string;
  /** `SHA256:…` */
  fingerprint: string;
}
/** keyboard-interactive prompts (an OTP) the server's session asks the person. */
export interface PromptMsg {
  type: "prompt";
  id: string;
  domain: string;
  title: string;
  prompts: { text: string; echo: boolean }[];
}
export interface HostkeyAnswerMsg {
  type: "hostkey_answer";
  id: string;
  accept: boolean;
}
export interface PromptAnswerMsg {
  type: "prompt_answer";
  id: string;
  /** One answer per prompt, in order. An empty array is a cancel. */
  answers: string[];
}

/** What the server asks the person over the link for a domain. */
export type DomainQuestionMsg = HostkeyConfirmMsg | PromptMsg;

// ---------------------------------------------------------------------------------------------------------------------
// The relay socket, for the 작업 공간 on a `password` domain: the person's terminal and files run on the server's session
// ---------------------------------------------------------------------------------------------------------------------

/** The person opened a terminal on a `password` domain: open a shell with the server-held account. */
export interface ShellOpenMsg {
  type: "shell_open";
  domain: string;
  cols: number;
  rows: number;
  /** The app's own correlation id, echoed in `shell_opened` / `shell_failed`. */
  ref?: string;
}
export interface ShellInputMsg {
  type: "shell_input";
  shell: number;
  data: string;
}
export interface ShellResizeMsg {
  type: "shell_resize";
  shell: number;
  cols: number;
  rows: number;
}
/** Either way: the shell is over (the app closed it, or the remote side exited or the connection dropped). */
export interface ShellCloseMsg {
  type: "shell_close";
  shell: number;
}
export interface ShellOpenedMsg {
  type: "shell_opened";
  shell: number;
  ref?: string;
}
export interface ShellFailedMsg {
  type: "shell_failed";
  reason: string;
  ref?: string;
}
export interface ShellOutputMsg {
  type: "shell_output";
  shell: number;
  data: string;
}

/** One file operation of the files pane on a `password` domain, run by the server on its session (paths are absolute). */
export type SftpRequest =
  | { op: "list"; path: string }
  | { op: "mkdir"; path: string }
  | { op: "rename"; from: string; to: string }
  /** `dir`: an empty directory (rmdir) rather than a file. */
  | { op: "remove"; path: string; dir: boolean }
  /** One entry's kind, size and permission bits (`entry`), or `missing` when there is nothing at `path`. */
  | { op: "stat"; path: string }
  /** Sets the permission bits (`0o000`–`0o7777`). */
  | { op: "chmod"; path: string; mode: number }
  /**
   * Opens `path` for writing; the answer's `handle` takes the chunks. Without `offset` the file is created or truncated;
   * with one (a resumed upload) the file is kept and written from `offset` on — refused when `offset` is past `size` or
   * past the remote file's end, so a resume never leaves a gap.
   */
  | { op: "upload_begin"; path: string; size: number; offset?: number }
  /** The next bytes, base64, at most {@link SFTP_CHUNK} of them. */
  | { op: "upload_chunk"; handle: number; data: string }
  | { op: "upload_end"; handle: number }
  /** Opens `path` for reading; the answer has its `handle` and `size`. `offset`: read from there (a resumed download). */
  | { op: "download_begin"; path: string; offset?: number }
  /** The next bytes (`data`, base64, at most {@link SFTP_CHUNK}); `eof` once there are none. */
  | { op: "download_chunk"; handle: number }
  /** Ends a transfer early; an upload's partial file stays where it is. */
  | { op: "transfer_abort"; handle: number };

/** One entry of a directory. */
export interface SftpEntry {
  name: string;
  kind: "dir" | "file" | "link" | "other";
  size: number;
  /** Seconds since the epoch. */
  mtime: number;
  /** The permission bits (`st_mode & 0o7777`), when the server read them. */
  mode?: number;
}

/** How many bytes one upload or download chunk carries at most — a bound on a frame (the socket takes 1 MB), not a policy. */
export const SFTP_CHUNK = 256 * 1024;

/** The person opened the files pane on a `password` domain: open an SFTP session with the server-held account. */
export interface SftpOpenMsg {
  type: "sftp_open";
  domain: string;
  /** The app's own correlation id, echoed in `sftp_opened` / `sftp_failed`. */
  ref?: string;
}
/** One operation on an open SFTP session; answered by `sftp_result` with the same `ref`. */
export interface SftpOpMsg {
  type: "sftp_op";
  sftp: number;
  ref: string;
  req: SftpRequest;
}
/** Either way: the SFTP session is over (the app closed it, or the connection dropped). */
export interface SftpCloseMsg {
  type: "sftp_close";
  sftp: number;
}
export interface SftpOpenedMsg {
  type: "sftp_opened";
  sftp: number;
  /** The domain's target directory as the server resolved it — where the pane starts. */
  home: string;
  ref?: string;
}
export interface SftpFailedMsg {
  type: "sftp_failed";
  reason: string;
  ref?: string;
}
/** The answer to one `sftp_op`. Only the fields its operation has are set. */
export interface SftpResultMsg {
  type: "sftp_result";
  sftp: number;
  ref: string;
  ok: boolean;
  error?: string;
  /** `list`. */
  entries?: SftpEntry[];
  /** `stat`: the entry (its `name` is the path's last part). */
  entry?: SftpEntry;
  /** `stat`: nothing is at the path. */
  missing?: boolean;
  /** `upload_begin` / `download_begin`. */
  handle?: number;
  /** `download_begin`: the file's size. */
  size?: number;
  /** `download_chunk`: base64. */
  data?: string;
  /** `download_chunk`: nothing more to read. */
  eof?: boolean;
}

/** What the server sends the app for the 작업 공간 on a `password` domain. */
export type SessionMsg =
  | ShellOpenedMsg
  | ShellFailedMsg
  | ShellOutputMsg
  | ShellCloseMsg
  | SftpOpenedMsg
  | SftpFailedMsg
  | SftpResultMsg
  | SftpCloseMsg;
