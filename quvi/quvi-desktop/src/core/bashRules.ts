// Which command lines for this PC's own bash are asked about (PCU-I6). The rules of the person's internal servers
// (commandRules.ts) say it for what every Unix has; here is what a personal computer has besides, and what those let run by itself
// because a server's scripts are its administrators' own.
import type { CommandJudgement, VerdictReason } from "@contracts/remote";
import { judgeCommand } from "./commandRules";
import { secretPlace } from "./pcAsks";
import { say } from "./i18n";

const base = (part: string, why: string): VerdictReason => ({ part, why, source: "base" });

/** By a command's name: whether the rest of its line is asked about. */
const ASKED: Record<string, { reads?: RegExp; why: () => string }> = {
  osascript: { why: () => say("shell.runsCode") },
  shortcuts: { reads: /^(list|view)\b/, why: () => say("shell.runsCode") },
  brew: { reads: /^(list|ls|info|search|outdated|deps|uses|leaves|config|doctor|home|--\S+)(\s|$)/, why: () => say("shell.installs") },
  port: { reads: /^(list|info|search|installed)\b/, why: () => say("shell.installs") },
  mas: { reads: /^(list|search|info|outdated)\b/, why: () => say("shell.installs") },
  installer: { why: () => say("shell.installs") },
  softwareupdate: { reads: /^(-l|--list|--history)\b/, why: () => say("shell.installs") },
  hdiutil: { reads: /^(info|imageinfo|verify)\b/, why: () => say("shell.settings") },
  defaults: { reads: /^(read|read-type|domains|find)\b/, why: () => say("shell.settings") },
  launchctl: { reads: /^(list|print|blame)\b/, why: () => say("shell.settings") },
  networksetup: { reads: /^-(get|list|show)\w*/, why: () => say("shell.settings") },
  scutil: { reads: /^--(dns|proxy|nwi|get)\b/, why: () => say("shell.settings") },
  systemsetup: { reads: /^-(get|list)\w*/, why: () => say("shell.settings") },
  pmset: { reads: /^-g\b/, why: () => say("shell.settings") },
  tccutil: { why: () => say("shell.settings") },
  spctl: { reads: /^(--status|-a|--assess)\b/, why: () => say("shell.settings") },
  csrutil: { reads: /^status\b/, why: () => say("shell.settings") },
  nvram: { reads: /^-p\b/, why: () => say("shell.settings") },
  xattr: { reads: /^(-l\b|[^-])/, why: () => say("shell.settings") },
  dscl: { why: () => say("shell.settings") },
  diskutil: { reads: /^(list|info|activity)\b/, why: () => say("shell.deletes") },
  tmutil: { reads: /^(status|list\w*|latestbackup|destinationinfo)\b/, why: () => say("shell.deletes") },
  trash: { why: () => say("shell.deletes") },
  security: { why: () => say("shell.secrets") },
};
const INTERPRETER = /^(bash|sh|zsh|dash|ksh|fish|python[\d.]*|node|deno|bun|ruby|perl|php|swift)$/;
const SYSTEM_PLACE = /^\/(usr\/(local\/)?s?bin|s?bin|opt\/homebrew\/s?bin|Applications\/[^\s]+)\//;

/** Where a command's name can stand. Quoted text that looks like one is asked about too: the wrong way is the safe one. */
const COMMAND = /(?:^|[;&|({`\n]|\b(?:then|do|else|elif|if|while|until|!|time|exec|nohup|env|command|xargs)\s)\s*(?:[A-Za-z_]\w*=\S*\s+)*(["']?)([^\s;&|(){}<>`"']+)\1([^;&|\n]*)/g;

function ownReasons(script: string): VerdictReason[] {
  const out: VerdictReason[] = [];
  for (const m of script.matchAll(COMMAND)) {
    const said = m[2]!;
    const rest = m[3]!.trim();
    const name = said.slice(said.lastIndexOf("/") + 1);
    const asked = Object.hasOwn(ASKED, name) ? ASKED[name]! : undefined;
    if (asked) {
      if (!asked.reads?.test(rest)) out.push(base(said, asked.why()));
    } else if (INTERPRETER.test(name)) {
      if (!/^(--version|-V|-v|--help)$/.test(rest)) out.push(base(said, say("shell.scriptFile")));
    } else if (said.includes("/") && !SYSTEM_PLACE.test(said)) out.push(base(said, say("shell.scriptFile")));
  }
  return out;
}

/** `dir` and `home` are absolute: what is written under `dir` is not asked about. */
export function judgeBash(script: string, dir: string, home: string): CommandJudgement {
  const placed = script.replace(/(^|[\s=:<>])~(?=\/|\s|$)/g, (_all, before: string) => before + home);
  const j = judgeCommand(placed, { kind: "fleet", alwaysAsk: [], remembered: false, cwd: dir });
  // Those rules speak of a server.
  const known = j.reasons.map((r) => ({ ...r, why: r.why.replaceAll(say("shell.wordBox"), say("shell.wordPc")) }));
  const mine = ownReasons(script).filter((r) => !known.some((k) => k.part === r.part));
  const secret = secretPlace(script);
  const reasons = [...known, ...mine, ...(secret === null ? [] : [base(secret, say("shell.secrets"))])];
  return reasons.length === 0 ? { verdict: "auto", reasons, autoBecause: j.autoBecause ?? "internal" } : { verdict: "ask", reasons };
}
