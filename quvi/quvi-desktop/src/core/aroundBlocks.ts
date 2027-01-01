// Which commands may take a way that Windows does not keep out of the places the person blocked (PCU-I12): a program that is
// already running, or one the system starts, does the work, and it is not marked as the command is. Pure. Read in the script as
// it is written, in whatever shell or language: what a program does by itself is not seen here.
import type { VerdictReason } from "@contracts/remote";
import { say } from "./i18n";

/** How the name of a share begins, also as `\\?\UNC\` and `\\.\UNC\`; an address of the web is none. */
const SHARE = String.raw`(?<!\b(?:https?|wss?|ftp):)[\\/]{2}(?:[?.][\\/]+UNC[\\/]+)?`;
const share = (rest: string): RegExp => new RegExp(SHARE + rest, "i");

const WAYS: readonly RegExp[] = [
  // Started later, or by the system: scheduled tasks, services, what starts at a sign-in.
  /\bschtasks\b|ScheduledTask|ScheduledJob|\bSchedule\.Service\b|TaskScheduler/i,
  /\bNew-Service\b|\bsc(\.exe)?\s+(\\\\\S+\s+)?(create|config)\b|__EventConsumer|CommandLineEventConsumer/i,
  /CurrentVersion\\Run|\\Startup\b|shell:(common )?startup|GetFolderPath\(.?(Common)?Startup/i,
  // Another program of the person's that is asked to do it.
  /\bexplorer(\.exe)?\b|Shell\.Application|ShellExecute|ShellWindows|GetActiveObject|BindToMoniker|GetTypeFrom(ProgID|CLSID)|\bGetObject\s*\(/i,
  /\bNew-Object\s[^\n;|]*-C\w*\s+(?!["']?(Scripting\.(Dictionary|FileSystemObject)|WScript\.Shell)\b)|\bCreateObject\s*\(/i,
  /\bOpenProcess\b|WriteProcessMemory|CreateRemoteThread|SetWindowsHookEx|SendKeys|SendInput|keybd_event|mouse_event|AppActivate|UIAutomation/i,
  // With other rights, on another machine that may be this one, or in one that has this PC's disks.
  /\brunas\b|\bg?sudo\b|\bpsexec/i,
  /PSSession\b|-ComputerName\b|\bwinrs\b/i,
  /\b(wsl|wslg)(\.exe)?\b|\b(docker|podman|nerdctl)(\.exe)?\s+(\S+\s+)*?(run|create|compose|cp)\b/i,
  /\bbitsadmin\b|BitsTransfer/i,
  // A whole drive as a share.
  share(String.raw`[^\\/\s"']+[\\/]+[a-z]\$`),
  share(String.raw`(localhost|127\.[\d.]+|0\.0\.0\.0|\[?::1\]?|[\w-]+\.ipv6-literal\.net)([\\/@]|$)`),
  /\bssh\b[^\n;|]*(localhost|127\.\d)/i,
];
const OPENS = /\b(invoke-item|ii|start-process|start|saps)\b/i;

const escaped = (s: string): string => s.replace(/[.*+?^${}()|[\]\\]/g, "\\$&");

/** `pcNames`: names and addresses this PC answers to. `blocked`: the paths of the blocked places. */
export function aroundBlocks(script: string, pcNames: readonly string[], blocked: readonly string[]): VerdictReason[] {
  const found = WAYS.map((re) => re.exec(script)?.[0]);
  const names = pcNames.filter((n) => n !== "").map(escaped);
  if (names.length > 0) found.push(share(String.raw`(${names.join("|")})([.@][^\\/\s]*)?[\\/]`).exec(script)?.[0]);
  // A document is handed to its program, which may be open already.
  const said = script.replaceAll("/", "\\").toUpperCase();
  if (OPENS.test(script)) found.push(blocked.find((b) => said.includes(b.toUpperCase())));
  return [...new Set(found.filter((f): f is string => f !== undefined).map((f) => f.trim()))].map((part) => ({ part, why: say("shell.around"), source: "base" }));
}
