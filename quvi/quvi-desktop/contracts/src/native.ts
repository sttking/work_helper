// The seam between the web console and the desktop app (q-play #1555, docs/spec/native_apps.md): what an app's
// preload puts on `window.quringNative`, and what `GET /native/versions` answers. This is the shell's copy of quring's
// contracts/src/native.ts with the 서버 work space (`serverSpace`) and the 원격 서버 picker (`remoteDirs`); the console
// that reads the bridge takes this copy, not a second one (quvi#10666).

/** One notification the console asks the app to show. A click brings the window forward on `url`. */
export interface NativeNotice {
  title: string;
  body: string;
  /** An address on the console's own site — the app opens nothing else. */
  url: string;
  /** Notifications with the same tag replace one another. */
  tag?: string;
}

/**
 * The console's attention state, sent on every live `unread` signal (console_push.md I30): the counts, whether the window
 * is behind others, and whether something new arrived while it was.
 */
export interface NativeAttention {
  /** The 🔔 count. */
  notices: number;
  /** Whether the chat has something unread. */
  chat: boolean;
  /** The window is hidden or without focus. */
  away: boolean;
  /** The count grew, or the chat turned unread, since the last signal. */
  grew: boolean;
}

/**
 * `window.quringNative` — present only inside an app. The web is given these and nothing else: no shell, no files, no
 * credentials. A company-internal extension adds its own members by declaration merging (`interface QuringNative`) and
 * writes them in its own preload bridge; the shell offers none of them.
 */
export interface QuringNative {
  platform: "desktop";
  /** The app's own version (not the console's). */
  version: string;
  /** Shows one notification; a click focuses the app and navigates to `url`. */
  notify(n: NativeNotice): void;
  /** The badge / tray count; the taskbar flashes when `away && grew`. */
  attention(a: NativeAttention): void;
  /**
   * The console's theme as the app's own panels should draw it (the 설정 theme, light or dark): its scheme and the colour
   * tokens named in {@link WORKSPACE_TOKENS}, as the page computes them. Colours only — the app takes nothing else from it.
   * The page gets nothing back.
   */
  workspace?: { style?(s: WorkspaceStyle): void };
  /**
   * A download link was just clicked (SHL-C22): its address on the server and the name it saves under, so the
   * app's own download panel shows it preparing before the server answers (a stopped sandbox waking). The page gets
   * nothing back — the panel is the app's, and neither progress, path nor result reaches the page. Absent in an app from
   * before it.
   * `coming`: the page itself began to read a file it will save under `name`; it is a download from then on. `key` is the page's own and
   * new each time. `came` ends it: the `blob:` address the page saves it from, said just before it does, or null when it could not be
   * read. Absent in an app from before them, and the two alone work in a window besides the main one.
   */
  downloads?: { expect(url: string, name: string): void; coming?(key: string, name: string): void; came?(key: string, url: string | null): void };
  /**
   * A conversation's 원격 서버 picker (ADR rd7pcn): the app opens its own window listing the servers the person may
   * attach and their directories (read through the app), and adds the chosen one to the conversation itself
   * (`POST /api/sessions/:id/remote-dirs`). The page passes the conversation's id (at most 128 characters) and gets nothing
   * back — it reads the conversation's list again on its live stream. Absent in an app from before it.
   */
  remoteDirs?: { pick(sessionId: string): void };
  /**
   * The app's own update (ADR vk3t9e): it restarts into a new version by itself while the person is away and nothing is open,
   * where `byItself` says so (not on macOS).
   * `onWaiting` calls `cb` at once and on every change with the version waiting, or null, and what keeps it out now in the person's
   * words (an app from before that gives none); `updated` is the update this version came in by; `restart` is the person's
   * [업데이트하고 다시 시작]. `unsent` gives the app the question it asks before a restart — does the page hold text not sent or
   * saved? — and a page that never gave it is taken to hold some. `drafts` carries what stands in the
   * conversations' inputs over that restart, by conversation: `give` is asked just before it, `take` gives it back once after it;
   * absent in an app that does not. Absent in an app from before it.
   */
  update?: {
    byItself: boolean;
    onWaiting(cb: (version: string | null, holds?: readonly string[]) => void): void;
    updated?: AppUpdated | null;
    restart(): void;
    unsent(ask: () => boolean): void;
    drafts?: { give(ask: () => Record<string, string>): void; take(): Record<string, string> };
  };
  /**
   * What the app asks the person on its own windows now (an approval, a secret's value), and how the ones of the last minutes
   * went. The console tells its agent, so that it does not speak of a window that has gone. What a window is for and nothing
   * it shows: no command, path, value or typed word. Absent in an app from before it, and in a window besides the main one.
   */
  asks?: {
    now(): Promise<NativeAsks>;
    /**
     * For the voice, asked by the person: what those windows show, without what is typed into them. `mark` draws a ring around the button
     * called `button` (its words, or `approve`/`reject`) and `write` puts words behind what stands in the window's field for them. Neither
     * presses, ticks or gives the keyboard. Absent in an app from before it.
     * `read` leaves out the names and paths of the PC, in `onAsking`; with `id`, that window alone comes with them: only when the person
     * asks about what stands there.
     */
    read?(id?: number): Promise<NativeAskWindow[]>;
    /**
     * For the agent that looks at the person's screen: what those windows show, without the names and paths of the PC and without what lets
     * them be guessed (how many, how big, of what kind, whether any was found). There is no way to ask for them. Absent in an app from before it.
     */
    readForAgent?(): Promise<NativeAskRead[]>;
    mark?(id: number, button: string): Promise<NativeMarked>;
    write?(id: number, text: string): Promise<NativeWritten>;
  };
  /**
   * 서버's work space: the app draws its own page — the host list, a tab per server with its terminals and files — over the
   * rectangle the console's 서버 screen leaves for it (`show`, CSS pixels, again whenever it moves), takes it down (`hide`),
   * brings a host's tab forward (`open`, by name) and paints with the console's theme (`style`, as `workspace.style`). The
   * page passes only a rectangle, a host name and colours, and gets nothing back: never an address, a key, a certificate or
   * a byte of a session. Not named `workspace`: that member is the theme for the app's panels. Absent in an app from before it.
   */
  serverSpace?: {
    show(rect: { x: number; y: number; width: number; height: number }): void;
    hide(): void;
    open(host: string): void;
    style(s: WorkspaceStyle): void;
  };
  /**
   * The voice's key anywhere on the PC, and a small window that shows the voice while the person is in another one. `key` names the
   * key (`Ctrl+Shift+Space`; empty for none); the app tells of that key only, and of no other. With the
   * keyboard on the page the key reaches it too, and it stops what the key would do there. `show` says what the voice does, or null when it is off. Main
   * window only. Absent in an app from before it.
   */
  voice?: {
    key(key: string): void;
    on(cb: (e: NativeVoiceEvent) => void): void;
    show(shown: NativeVoiceShown | null): void;
    /** How loud the sound of the state is, 0 to 1; as often as the page likes. */
    level(level: number): void;
  };
  /**
   * The app answers this page's `getDisplayMedia`, made on the person's press, with the sound of the PC; the picture that comes with it is
   * the page itself. Absent where the system gives no such sound, and in an app from before it.
   */
  pcSound?: true;
  /** The same request for a picture alone gives one window, which the person picks from the app's own menu. */
  windowPicture?: true;
  /**
   * Speaking into another program's window: the app has the key and puts the text at that window's caret, the page records and writes
   * down. `key` names it as `voice.key` does. After `start` the page answers once with `text`, unless `cancel` comes first: `why` says
   * in the person's language what went wrong, and a text with a `why` is offered for copying and not put in. Main window only, on
   * Windows only. Absent in an app from before it.
   */
  dictate?: {
    key(key: string): void;
    on(cb: (e: NativeDictateEvent) => void): void;
    level(level: number): void;
    text(said: { text: string; why?: string }): void;
  };
}

export type NativeDictateEvent =
  | { what: "start" | "finish" | "cancel" }
  /** The key was pressed in the app's own window, where nothing is put in. */
  | { what: "here" }
  | { what: "taken"; taken: boolean };

/** What happened to the voice key, or in the small window. */
export type NativeVoiceEvent =
  /**
   * The key went down, has been down long enough to be a hold, or was let go. In another window, and in a part of this one that the
   * app draws itself (서버's terminals, an approval), the app may learn of a tap's end late, and on macOS never of a hold
   * of a key without Ctrl, Alt or Meta.
   * The same of the logo in the small window, whose tap ends in `mic` instead of `up`.
   */
  | { what: "down" | "held" | "up" }
  /** Whether another program has the key, so that it does nothing outside this page. */
  | { what: "taken"; taken: boolean }
  /** The small window's own buttons. `mic`: what a tap of the voice's logo does. */
  | { what: "end" | "mic" }
  /** A line of the small window was pressed, and the main window is in front: where the first card waits, or the conversation of `work`. */
  | { what: "waits" }
  | { what: "work"; work: string };

/** What the small window shows of a voice that is on. The words are drawn and kept nowhere. */
export interface NativeVoiceShown {
  state: "listening" | "hearing" | "thinking" | "speaking" | "closed";
  /** What is drawn instead of `state`: it is still connecting, or its sound is kept from being heard. Absent from a console from before it. */
  shape?: "opening" | "blocked";
  /** The state in the person's language. */
  words: string;
  person: string;
  model: string;
  /** All that is drawn beside the logo, instead of the three above. Absent from a console from before it. */
  view?: NativeVoiceView;
}

/** What the small window draws, each text in the person's language. The console draws the same in a browser (`voice/smallView.ts`). */
export interface NativeVoiceView {
  words: string;
  alert: string;
  person: string;
  model: string;
  isUnsure: boolean;
  isPersonLast: boolean;
  logo: string | null;
  isOn: boolean;
  mic: { label: string; isClosed: boolean } | null;
  end: string | null;
  open?: string;
  waits: { text: string; note: string; few: string } | null;
  /** `id`: the conversation, as the event `work` names it. `since`: epoch milliseconds. */
  running: { id: string; title: string; doing: string; since?: number }[];
  runningFew: string;
  more: string;
  ended: { id: string; title: string; when: string; isFailed: boolean } | null;
}

/** The app's own windows, oldest first. Times are epoch milliseconds of the PC. */
export interface NativeAsks {
  open: { about: string; conversation?: string; since: number }[];
  /** `closed`: gone without an answer given on this PC — closed, out of time, or answered on another device. */
  ended: { about: string; conversation?: string; end: "approved" | "rejected" | "answered" | "closed"; at: number }[];
}

/** `behind`: another window stands before it. `none`: no such button there. `gone`: the window is not there any more. */
export type NativeMarked = "marked" | "disabled" | "behind" | "none" | "gone";
/** `none`: it has no field that takes spoken words. */
export type NativeWritten = "written" | "too-long" | "behind" | "none" | "gone";

/** One of the app's own windows as it stands. What has the shape of a secret is masked. */
export interface NativeAskWindow {
  id: number;
  about: string;
  conversation?: string;
  /** The person sees it now; the others wait behind it. */
  shown: boolean;
  lines: string[];
  buttons: { name: string; answers?: "approve" | "reject"; disabled?: true }[];
  /** What can be ticked, and whether it is. */
  choices?: { name: string; on: boolean }[];
  /** Never what stands in one. `writable`: it takes words the person says; one for a value never does. */
  fields?: { name: string; writable: boolean }[];
  /** What it shows besides, told only by a `read` of this window by its `id`. */
  onAsking?: string[];
  /** What the window shows to the person alone. */
  withheld?: string[];
}

/** One of those windows as the agent gets it. */
export type NativeAskRead = Pick<NativeAskWindow, "about" | "conversation" | "shown" | "lines" | "buttons" | "choices" | "fields">;

/** A version received, waiting to go in. */
export interface UpdateWaiting {
  version: string;
  /** What keeps it from going in by itself now, in the person's words; empty before the first look. */
  holds: readonly string[];
}

/** The update the running version came in by. */
export interface AppUpdated {
  version: string;
  /** When it first ran here, in ms. */
  at: number;
  /** What changed for the person since the version before, newest first; may be empty. */
  changes: readonly string[];
}

/** The console's colour tokens the app's panels draw with (console.css) — the page sends their values, nothing else. */
export const WORKSPACE_TOKENS = [
  "--fill-ground",
  "--fill-surface",
  "--fill-surface-alt",
  "--fill-brand",
  "--fill-brand-weak",
  "--text-primary",
  "--text-secondary",
  "--text-tertiary",
  "--text-quaternary",
  "--text-on-brand",
  "--text-danger",
  "--text-warning",
  "--text-success",
  "--border-line",
] as const;

export interface WorkspaceStyle {
  scheme: "light" | "dark";
  /** Token name (one of {@link WORKSPACE_TOKENS}) → its computed value. */
  tokens: Record<string, string>;
}

/** One installer file of a release. */
export interface AppFile {
  file: string;
  size: number;
}

/** `GET /native/versions` — the highest released version per app, and its files; null where none is released. */
export interface AppVersions {
  desktop: { version: string; windows: AppFile | null; mac: AppFile | null } | null;
}
