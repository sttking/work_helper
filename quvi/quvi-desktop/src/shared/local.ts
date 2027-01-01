// The app's own windows (approval, OTP prompt, login wait, a notice or a confirmation, a secret slot's value, a sealed
// value, the 원격 서버 picker) are bundled local pages, never remote content. This is what their preload gives them and
// what each page is handed and answers. The shell's own pages are listed here; a company-internal extension's are not, and
// name theirs by declaration merging — `declare module "@shell/shared/local" { interface ExtensionLocalPages { target: true } }`
// — with the page's script bundled from its manifest (scripts/extensionManifest.mts), so `openLocal("target", …)` needs no
// cast.
import type { PageAsk } from "../core/askWindow";
import type { AskWay } from "../core/pcShell";
import type { Thing } from "../core/pcUse";

export type ShellLocalPage = "approval" | "prompt" | "login" | "message" | "secret" | "seal" | "stepup" | "remote-picker" | "pc-files" | "pc-grant" | "pc-look" | "pc-use-grant";

/** Declaration-merging point: one key per local page an extension adds. The value's type is not read. */
export interface ExtensionLocalPages {}

export type LocalPage = ShellLocalPage | Extract<keyof ExtensionLocalPages, string>;

/** `window.quringLocal` in a local page. */
export interface LocalApi {
  /** What the app handed this window. */
  input(): Promise<unknown>;
  /** The answer; the window closes. */
  submit(value: unknown): void;
  /** A button that does something without closing the window. */
  action(name: string): void;
  /** A question to the main process that the window waits for. */
  request(name: string, payload: unknown): Promise<unknown>;
  /** A panel's page says how high its content is. */
  height(px: number): void;
  /** A panel's page is told each time it is shown, and how many more wait behind it. */
  onShown(cb: (s: PanelShown) => void): void;
  /** The app asks the page what stands on it, or to mark a button or fill the field for the voice (core/askWindow.ts). */
  onEye(answer: (ask: PageAsk) => unknown): void;
}

export interface PanelShown {
  /** Asks waiting behind this one. */
  behind: number;
  /** It came up just now — not only `behind` changed. */
  fresh: boolean;
}

export const LocalChannel = {
  input: "local:input",
  submit: "local:submit",
  action: "local:action",
  request: "local:request",
  height: "local:height",
  shown: "local:shown",
  eye: "local:eye",
  eyeTold: "local:eye-told",
} as const;

// ---- approval ----
export interface ApprovalInput {
  heading: string;
  rows: [label: string, value: string][];
  /** The labels of the rows that name a file or a folder of this PC (QAP-C36). */
  pcNames?: string[];
  /** The exact command / path / content, already made visible (core/visible.ts). */
  body?: { label: string; text: string; hadHidden: boolean };
  accept: string;
  reject: string;
  /** Offer a button that opens the person's own terminal on the call's server (the `terminal` action; an extension's). */
  terminal: boolean;
  /** Replaces the page's note on what approving does (a domain whose account quring keeps runs on quring). */
  note?: string;
  /**
   * Why quring's rules ask this call (ADR i0qt3s), every string already made visible: each reason's `part` is marked where
   * it occurs in `body`. `untold`: its `why` is for the person only, not for the voice or the agent (PCF-I20). Absent from an older server, or when the call has no command rules (a package send).
   */
  verdict?: { reasons: { part: string; why: string; source: string; untold?: true }[] };
  /** Offer "do not ask again for this exact command in this conversation" — for a command tool (core/ownJudgement.ts); kept on this PC. */
  offerRemember?: boolean;
  /** No refusal reason to type: nothing is told to a conversation's agent (the network through the PC's window). */
  noReason?: boolean;
  /** A choice of the call kind's own beside the approval, never ticked when the window opens. */
  option?: string;
  /** A warning above the buttons — what becomes of a secret slot's value in this command (core/secrets.ts). */
  caution?: string;
}
/**
 * `reason`: what the person typed (optional), passed to the conversation's agent. `remember`: approved with "do not ask
 * again" ticked — only ever true with `approve`. `option`: approved with `ApprovalInput.option` ticked, likewise.
 */
export type ApprovalOutput = { approve: boolean; reason?: string; remember?: boolean; option?: boolean };

// ---- a secret slot's value (core/secrets.ts, ADR v7sq2k) ----
export interface SecretInput {
  name: string;
  /** The agent's description, already made visible — shown as the agent's words, never as the app's. */
  about: string;
  /** The declared prefix, made visible; null when none. */
  startsWith: string | null;
  conversation: string;
  /** The conversation holds a value under this name already — putting one replaces it. */
  replacing: boolean;
  expiresAt: string;
}
/** The value, or a refusal with the person's words. The window never gets the value back. */
export type SecretOutput = { value: string } | { reject: true; reason?: string };

// ---- a value sealed where it is typed (core/seal.ts, ADR cymb1p) ----
export interface SealInput {
  key: string;
  /** Where it goes, in words — the service, and the node for a node's override. */
  target: string;
  /** The nodes whose keys the app checked — the only ones that can open it. */
  nodes: string[];
  conversation: string;
  expiresAt: string;
}
/** The value, or nothing — a closed window puts nothing in. */
export type SealOutput = { value: string } | { cancel: true };

// ---- keyboard-interactive prompt (a `password` domain's session on quring asks it through the relay link) ----
export interface PromptInput {
  title: string;
  instructions: string;
  prompts: { prompt: string; echo: boolean }[];
}
export type PromptOutput = string[];

// ---- the SSH certificate issuer's pages: the Tier-1 step-up, and the below-Tier-1 login (core/stepUp.ts, core/idToken.ts) ----
export interface StepUpInput {
  /** `step-up`: a Tier-1 connection's login and WebAuthn approval; `login`: the below-Tier-1 login. */
  kind: "step-up" | "login";
  /** The reach declaration's host name (`step-up`), or the issuer's host (`login`). */
  host: string;
  /** The account the connection logs in as (`step-up`); empty for `login`. */
  principal: string;
}

// ---- the 원격 서버 picker (core/remotePicker.ts, main/remotePicker.ts) ----
// The window asks the main process (`request`) step by step; it never reaches quring or a server itself. The main process
// checks every answer it is sent against what it read from quring, not against what the window says.
export type PickerAnswer<T> = ({ ok: true } & T) | { ok: false; reason: string };

/** `state`: the servers the person may attach, as quring listed them, each with its account and tier in words. */
export interface PickerHost {
  host: string;
  kind: "customer" | "fleet";
  usable: boolean;
  /** quring's `reason` it cannot be attached now. */
  why: string | null;
  /** The account commands log in as (core/remotePicker.ts `describeCandidate`). */
  account: string;
  /** The tier in words; null when not known (a customer server). */
  tier: string | null;
}
/** `linked`: null when the conversation's state could not be read (nothing is said then). */
export type PickerStateAnswer = PickerAnswer<{ linked: boolean | null; hosts: PickerHost[]; aliases: string[] }>;

/** `browse` `{host}` (a session on the host, its first directory) and `list` `{path}`: one directory's subdirectories. */
export type PickerListAnswer = PickerAnswer<{
  host: string;
  path: string;
  parent: string | null;
  crumbs: { name: string; path: string }[];
  dirs: string[];
  /** Some entries were left out (a bound on how many links are looked into). */
  partial: boolean;
}>;

/** `attach`: the choice, posted by the main process with the person's own token. */
export interface PickerAttach {
  host: string;
  alias: string;
  dir: string;
}
export type PickerAttachAnswer = PickerAnswer<Record<never, never>>;

// ---- sign-in ----
export interface LoginInput {
  server: string;
  /** The person just signed out. */
  signedOut: boolean;
}
/** Asked by the page once it is up. `options`: `SignInOptions | null` (core/signIn.ts). `logos`: `SignInLogos`. */
export type LoginRequest = "options" | "logos";
/** The deployment's own logos as `data:` addresses; null where the product's own stands. */
export interface SignInLogos {
  light: string | null;
  dark: string | null;
}

// ---- a notice or a confirmation (main/message.ts) — what an OS message box was ----
export interface MessageInput {
  kind: "info" | "warning" | "error" | "question";
  /** What it is about: the small line above the heading, and the title of its window when it is one. */
  title: string;
  /** The heading. */
  message: string;
  rows?: [label: string, value: string][];
  /** A value to check exactly (a host key's fingerprint), in monospace under its label, before `detail`. */
  code?: { label: string; text: string };
  detail?: string;
  /** What failed, as the error said it, in monospace under 자세히. */
  error?: string;
  /** The buttons, the first the main one (drawn rightmost); absent: one [확인]. */
  buttons?: string[];
  /** The button that has the keyboard when it opens (Enter presses it); default the first. */
  defaultId?: number;
  /** The main button removes something: drawn red. */
  danger?: boolean;
}
/** The index of the button pressed. */
export type MessageOutput = number;

// ---- the files of this PC (main/pcFiles/pcFilesUse.ts) ----
/** What the window shows; every request answers with it anew. */
export interface PcFilesState {
  /** Whether folders of this PC can be opened and blocked at all. */
  folders: boolean;
  /** Null: this PC could not be asked. */
  held: "system" | "app" | null;
  /** `brief`: where and how it holds, as its row says; `note`: all of it, with its range and its day. */
  grants: { id: string; path: string; brief: string; note: string }[];
  /** What no grant for all conversations stands for yet, and the person may allow here beforehand. */
  allowable: Thing[];
  /** The one the person is about to allow, and which ones of it there are (cameras). Null after every other press. */
  asking: { thing: Thing; names: string[] } | null;
  blocked: string[];
  /** Paths of folders whose names suggest closing them. Null: not looked for. */
  suggested: string[] | null;
  record: { at: string; what: string; path: string }[];
  /** What the last press came to, when it did not do what it says. */
  problem: string | null;
}

/** A place offered in the window that grants one (main/pcFiles/pcGrantAsk.ts). */
export interface PcGrantOffer {
  path: string;
  kind: "folder" | "file";
  /** Why it is offered; `chosen`: the person picked it in the system's dialog. */
  why: "name" | "recent" | "before" | "chosen" | "reading";
  /** It is granted the third time: the window offers once to keep it open. */
  third: boolean;
}

/** Every text already made visible. The page answers `{ places: string[], subfolders, scope }`, or null for none. */
export interface PcGrantInput {
  look: string;
  why: string;
  said: string | null;
  conversation: string;
  server: string;
  model: string;
  /** How many others see the conversation. */
  viewers: number;
  changes: boolean;
  want: "folder" | "file" | null;
  offers: PcGrantOffer[];
  scope: "conversation" | "standing";
  subfolders: boolean;
  standingAllowed: boolean;
  standingDays: number | null;
}

/** What the page's `folder` and `file` requests (the system's dialog) answer. */
export interface PcGrantState {
  offers: PcGrantOffer[];
  /** Those just picked. */
  added: string[];
  problem: string | null;
}

// ---- the files of this PC that are asked for before they are read (main/pcFiles/lookAsk.ts) ----
export interface PcLookInput {
  conversation: string;
  /** Where what is read goes. */
  server: string;
  model: string;
  /** Files the look marked, each with what marked it in words. Every string is made visible already. */
  marked: { key: string; name: string; folder: string; why: string[] }[];
  /** Files whose words could not be read, one group for each granted folder. */
  unreadable: { folder: string; path: string; names: string[] }[];
}
/** What may be read: keys of marked files, and granted folders whose unreadable files may. A window closed without one leaves all out. */
export interface PcLookOutput {
  files: string[];
  folders: string[];
}

// ---- things of this PC besides its files (main/pcUse/useAsk.ts) ----
export interface PcUseGrantInput {
  /** `names`: the ones to pick from, empty for what a PC has one of. */
  things: { thing: Thing; names: string[]; picked: string | null }[];
  /** The agent's reason, and what the person typed; null when the turn is not of their own words. */
  why: string;
  said: string | null;
  conversation: string;
  server: string;
  model: string;
  /** Others who see the conversation. */
  viewers: number;
  scope: "conversation" | "standing";
  standingAllowed: boolean;
  standingDays: number | null;
  /** For the command line: which commands may be asked about, and what is picked at first. */
  asks: { first: AskWay; ways: AskWay[] } | null;
  /** For the command line and the screen of a PC where places can be blocked: whether the agent is kept out of them there. Null: nothing to say. */
  keepsBlocked: boolean | null;
}
