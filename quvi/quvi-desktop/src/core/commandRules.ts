import type { CommandJudgement, VerdictReason } from "@contracts/remote";
import { say } from "./i18n";

/**
 * quring's command rules (ADR i0qt3s): one rule set, in code, applied by the app server to every command a conversation's
 * agent asks to run on a server — a customer domain's relay call and an internal box's fleet call alike.
 *
 * ⚠ **The rules catch mistakes; they are not a boundary.** The boundary is the account the command runs as, on the
 * server, set by its owner. The command string is judged as if an adversary wrote it: the agent reads logs, pages and
 * files that can steer it.
 *
 * ⚠ **On a customer server, default is ask.** A line runs unasked only when every command {@link readShell} finds in it
 * is on {@link READ_ONLY_COMMANDS} with its arguments inside that entry's constraints, or only holds the line together,
 * and it writes no file (ADR hv3n8c). What the reader cannot read with certainty is asked, never guessed. A read-only
 * command missing from the list costs the person a press, never a silent run.
 *
 * ⚠ **On an internal box (ADR rq4vj8), a command runs unless something in it is on the ask list** — {@link ASK_KINDS}
 * and {@link INTERNAL_CHECKS}, read off every command the line runs by the same reader. What it cannot read is asked.
 *
 * Pure: no I/O. The always-ask patterns and the remembered approvals are looked up by the caller and passed in.
 */

/**
 * Whose server the command runs on (ADR rq4vj8): `ship` — a customer domain, where only the read-only list runs unasked;
 * `fleet` — an internal box, where a command runs unasked unless something in it is on the ask list.
 */
export type RuleKind = 'ship' | 'fleet';

export interface CommandRuleOptions {
  kind: RuleKind;
  /** Plain-text patterns (not regular expressions) a server's manager added: a command containing one is always asked. */
  alwaysAsk: readonly string[];
  /** The person approved this exact command string on this server in this conversation and asked not to be asked again. */
  remembered: boolean;
  /** The directory the command runs in (a 원격 서버's start directory), when the caller knows it: under `tmp`, the line is in `/tmp` (ADR tw8cxi). */
  cwd?: string;
  /**
   * The trusted git organisation the deployment names (`CommandRulesSettings.trustedGitOrgs`), each a git host and an
   * owner, `github.com/acme`: on an internal box, code cloned, fetched or pulled from it runs unasked. Absent or empty:
   * none — every such command is asked.
   */
  trustedGitOrgs?: readonly string[] | null;
}

export type PathRuleOptions = Omit<CommandRuleOptions, 'remembered' | 'kind' | 'cwd' | 'trustedGitOrgs'> & {
  /** Whose server a written file goes to; absent, a write is asked. */
  kind?: RuleKind;
  /** The remote server's start directory; absent, a write is asked. */
  dir?: string;
  /** The bytes a write puts there; absent, it is judged by its path alone. */
  content?: Uint8Array;
};

/** One word as the shell hands it to the command: quotes removed. */
export interface Word {
  /** The word after quote removal — what the command receives. */
  text: string;
  /** The word as written, quotes included. */
  raw: string;
  /** It has an unquoted `*`, `?`, `[` or `]` — the shell may expand it into names on the server. */
  glob: boolean;
}

const base = (part: string, why: string): VerdictReason => ({ part, why, source: 'base' });

const INVISIBLE_WHY = (): string => say('rule.controlChar');
const UNCLOSED_WHY = (): string => say('rule.openQuote');
const GLOB_WHY = (): string => say('rule.bareGlob');

// ---------------------------------------------------------------- reading options as getopt would

/** `--name` or `--name=value` → `name`; null for anything else, the bare `--` included. */
function longName(w: string): string | null {
  if (!w.startsWith('--') || w.length === 2) return null;
  const eq = w.indexOf('=');
  return w.substring(2, eq < 0 ? undefined : eq);
}

/**
 * Whether option `name` may stand for one of `names`. GNU getopt_long and git accept any unambiguous prefix of a long
 * option (`--out=x` is `--output=x`), so a prefix of a forbidden name counts as it.
 */
function namesOneOf(name: string, names: readonly string[]): boolean {
  return name !== '' && names.some((f) => f.startsWith(name));
}

/**
 * The letters of a single-dash cluster (`-rn`), up to and including the first that takes a value: what follows it in the
 * word is that value, not more options. `value`: letters that take one; `optional`: letters whose value can only be
 * attached. Null for a word that is not a short-option cluster (`-` alone is a file).
 */
function shortLetters(w: string, value = '', optional = ''): string[] | null {
  if (!w.startsWith('-') || w.startsWith('--') || w.length === 1) return null;
  const out: string[] = [];
  for (const c of w.substring(1)) {
    out.push(c);
    if (value.includes(c) || optional.includes(c)) break;
  }
  return out;
}

interface OptionShape {
  /** Short letters that take a value (attached, or the next word). */
  value?: string;
  /** Short letters whose value can only be attached. */
  optional?: string;
  /** Long options that take a value as the next word when written without `=`. */
  longValue?: readonly string[];
}

/**
 * The positional arguments, as getopt sees them: options and the values they take are left out, and every word after a
 * bare `--` is positional. A value-taking option this does not know of makes its value look positional — which only ever
 * asks more, never less.
 */
function positionals(args: readonly Word[], shape: OptionShape): Word[] {
  const out: Word[] = [];
  let ended = false;
  for (let i = 0; i < args.length; i++) {
    const w = args[i]!.text;
    if (ended || w === '-' || !w.startsWith('-')) {
      out.push(args[i]!);
      continue;
    }
    if (w === '--') {
      ended = true;
      continue;
    }
    const long = longName(w);
    if (long != null) {
      if (!w.includes('=') && namesOneOf(long, shape.longValue ?? [])) i++;
      continue;
    }
    const letters = shortLetters(w, shape.value, shape.optional)!;
    const last = letters[letters.length - 1]!;
    // A value-taking letter at the end of the cluster takes the next word.
    if ((shape.value ?? '').includes(last) && letters.length === w.length - 1) i++;
  }
  return out;
}

interface Forbidden {
  short?: string;
  long?: readonly string[];
  /** Exact words (find's actions). */
  words?: readonly string[];
}

/**
 * Every argument that names a forbidden option. Each word is read on its own — a word that is another option's value is
 * read too, so a forbidden name is never hidden behind an option this does not model.
 */
function forbiddenParts(args: readonly Word[], f: Forbidden, value = '', optional = ''): string[] {
  const out: string[] = [];
  for (const a of args) {
    const w = a.text;
    if (f.words?.includes(w)) {
      out.push(w);
      continue;
    }
    const long = longName(w);
    if (long != null) {
      if (namesOneOf(long, f.long ?? [])) out.push(w);
      continue;
    }
    const letters = shortLetters(w, value, optional);
    if (letters != null && letters.some((c) => (f.short ?? '').includes(c))) out.push(w);
  }
  return out;
}

// ---------------------------------------------------------------- the fixed list

/** One command of the fixed list. */
export interface CommandRule {
  /** What it may be given, for the person reading the list. */
  readonly note: string;
  /**
   * Its arguments are checked for options, so an unquoted glob is asked: the shell expands it into the server's file
   * names, and a name like `-delete` or `--output=x` would become an option the string does not show.
   */
  readonly constrained: boolean;
  /** The parts of its arguments that make it more than a read — none when it only reads. */
  readonly check: (args: readonly Word[]) => VerdictReason[];
}

const plain = (note = 'any arguments — it only reads'): CommandRule => ({ note, constrained: false, check: () => [] });

const forbidding = (name: string, note: string, f: Forbidden, value = '', optional = ''): CommandRule => ({
  note,
  constrained: true,
  check: (args) => forbiddenParts(args, f, value, optional).map((p) => base(p, say('rule.optionWrites', { name, option: p }))),
});

/** A command whose first argument is a subcommand of `allowed` — no option before it, since an option there can change which. */
const subcommand = (name: string, allowed: readonly string[], rest: (sub: string, args: readonly Word[]) => VerdictReason[] = () => []) =>
  (args: readonly Word[]): VerdictReason[] => {
    const first = args[0];
    if (first == null) return [base(name, say('rule.needsReadSub', { name, allowed: allowed.join(', ') }))];
    if (first.text.startsWith('-')) {
      return [base(first.text, say('rule.optionBeforeSub', { name, option: first.text }))];
    }
    if (!allowed.includes(first.text)) {
      return [base(first.text, say('rule.notReadSub', { name, sub: first.text, allowed: allowed.join(', ') }))];
    }
    return rest(first.text, args.slice(1));
  };

const GIT_READS = ['status', 'log', 'diff', 'show', 'rev-parse', 'ls-files', 'describe'] as const;
const GIT_BRANCH_FLAGS = ['-a', '-r', '-v', '-vv', '--list', '--all', '--remotes', '--show-current'] as const;
const SYSTEMCTL_READS = ['status', 'is-active', 'is-enabled', 'is-failed', 'list-units', 'list-timers', 'show', 'cat'] as const;
/** Options with no value, allowed before systemctl's subcommand (getopt takes the first non-option as the subcommand). */
const SYSTEMCTL_LEADING = ['--user', '--system', '--no-pager', '--full', '-l', '--all', '-a', '--no-legend', '-q', '--quiet', '--plain'] as const;
const DOCKER_READS = ['ps', 'images', 'logs', 'inspect'] as const;
const JOURNALCTL_WRITES = [
  'vacuum-size', 'vacuum-files', 'vacuum-time', 'rotate', 'flush', 'sync', 'relinquish-var', 'smart-relinquish-var',
  'setup-keys', 'update-catalog', 'cursor-file',
] as const;
const FIND_ACTIONS = ['-exec', '-execdir', '-ok', '-okdir', '-delete', '-fprint', '-fprint0', '-fprintf', '-fls'] as const;

/** The option that makes systemctl connect to another server over ssh, after the subcommand too. */
const systemctlHost = (args: readonly Word[]): VerdictReason[] =>
  forbiddenParts(args, { short: 'H', long: ['host'] }, 'tpPsnoMH').map((p) => base(p, say('rule.systemctlHost', { option: p })));

const systemctl: CommandRule = {
  note: `subcommand one of ${SYSTEMCTL_READS.join(' ')} (no -H/--host); before it only ${SYSTEMCTL_LEADING.join(' ')}`,
  constrained: true,
  check: (args) => {
    let i = 0;
    while (i < args.length && (SYSTEMCTL_LEADING as readonly string[]).includes(args[i]!.text)) i++;
    return subcommand('systemctl', SYSTEMCTL_READS, (_sub, rest) => systemctlHost(rest))(args.slice(i));
  },
};

const git: CommandRule = {
  note: `subcommand one of ${GIT_READS.join(' ')} (no --output), or branch with only ${GIT_BRANCH_FLAGS.join(' ')}; no global option before the subcommand (-c, --exec-path, …)`,
  constrained: true,
  check: subcommand('git', [...GIT_READS, 'branch'], (sub, rest) => {
    if (sub === 'branch') {
      return rest
        .filter((a) => !(GIT_BRANCH_FLAGS as readonly string[]).includes(a.text))
        .map((a) => base(a.text, say('rule.gitBranch', { allowed: GIT_BRANCH_FLAGS.join(' '), text: a.text })));
    }
    return forbiddenParts(rest, { long: ['output'] }).map((p) => base(p, say('rule.gitOutput', { option: p })));
  }),
};

const docker: CommandRule = {
  note: `subcommand one of ${DOCKER_READS.join(' ')}, or stats with --no-stream; no option before the subcommand`,
  constrained: true,
  check: subcommand('docker', [...DOCKER_READS, 'stats'], (sub, rest) =>
    sub === 'stats' && !rest.some((a) => a.text === '--no-stream') ? [base('stats', say('rule.dockerStats'))] : [],
  ),
};

const top: CommandRule = {
  note: 'only with -b (batch mode)',
  constrained: true,
  check: (args) => (args.some((a) => (shortLetters(a.text, 'dnopuUEe', 'w') ?? []).includes('b')) ? [] : [base('top', say('rule.top'))]),
};

const uniq: CommandRule = {
  note: 'at most one file (a second one is its output)',
  constrained: true,
  check: (args) =>
    positionals(args, { value: 'fsw', longValue: ['skip-fields', 'skip-chars', 'check-chars'] })
      .slice(1)
      .map((a) => base(a.text, say('rule.uniqOut', { text: a.text }))),
};

const date: CommandRule = {
  note: 'no -s/--set, and no argument but a +FORMAT',
  constrained: true,
  check: (args) => [
    ...forbiddenParts(args, { short: 's', long: ['set'] }, 'dfr', 'I').map((p) => base(p, say('rule.dateOption', { option: p }))),
    ...positionals(args, { value: 'dfr', optional: 'I', longValue: ['date', 'file', 'reference'] })
      .filter((a) => !a.text.startsWith('+'))
      .map((a) => base(a.text, say('rule.dateSet', { text: a.text }))),
  ],
};

const hostname: CommandRule = {
  note: 'no name, no -F/--file, no -b/--boot',
  constrained: true,
  check: (args) => [
    ...forbiddenParts(args, { short: 'Fb', long: ['file', 'boot'] }, 'F').map((p) => base(p, say('rule.hostnameOption', { option: p }))),
    ...positionals(args, { value: 'F', longValue: ['file'] }).map((a) => base(a.text, say('rule.hostnameSet', { text: a.text }))),
  ],
};

/** The values of `-e`/`--expression`, or the first positional when there is none — the script sed runs. */
function sedScripts(args: readonly Word[]): string[] {
  const out: string[] = [];
  for (let i = 0; i < args.length; i++) {
    const w = args[i]!.text;
    const long = longName(w);
    if (long != null) {
      if (namesOneOf(long, ['expression'])) out.push(w.includes('=') ? w.substring(w.indexOf('=') + 1) : (args[++i]?.text ?? ''));
      continue;
    }
    const letters = shortLetters(w, 'efl', 'i');
    if (letters == null) continue;
    if (letters[letters.length - 1] === 'e') {
      const rest = w.substring(1 + letters.length);
      out.push(rest !== '' ? rest : (args[++i]?.text ?? ''));
    } else if ('fl'.includes(letters[letters.length - 1]!) && w.length === letters.length + 1) i++;
  }
  if (out.length > 0) return out;
  const first = positionals(args, { value: 'efl', optional: 'i', longValue: ['expression', 'file', 'line-length'] })[0];
  return first == null ? [] : [first.text];
}

/** A `w`, `W` or `e` command of a sed script, or the `w`/`e` flag of an `s` command — it writes a file or runs one. */
const SED_WRITE_OR_RUN = /(^|[\s;{}!0-9$,/gpIiMm])[wWe](\s|$|;|})/;

/**
 * Reads a sed script command by command: `s` takes any character as its delimiter, and `w` and `e` take a file or a command
 * with no space after them, so the shape of the letters does not tell. A script the rules cannot read is `unread`.
 */
function sedReads(s: string): 'reads' | 'writes-or-runs' | 'unread' {
  const n = s.length;
  // Past the first `d` from `from` that no backslash precedes, or -1.
  const past = (from: number, d: string): number => {
    for (let i = from; i < n; i++) {
      if (s.charAt(i) === '\\') i++;
      else if (s.charAt(i) === d) return i + 1;
    }
    return -1;
  };
  const at = (i: number, set: string): boolean => i < n && set.includes(s.charAt(i));
  let i = 0;
  while (true) {
    while (at(i, ' \t\n;')) i++;
    // Addresses: a number, `$`, `/regex/`, `\cregexc`, a comma and a range, and the `!` after them.
    while (at(i, '0123456789$~+,! \t/\\')) {
      const c = s.charAt(i++);
      if (c === '/' || c === '\\') {
        if (c === '\\' && i === n) return 'unread';
        i = c === '/' ? past(i, c) : past(i + 1, s.charAt(i));
        if (i < 0) return 'unread';
        while (at(i, 'IM')) i++;
      }
    }
    if (i === n) return 'reads';
    const cmd = s.charAt(i++);
    if ('wWe'.includes(cmd)) return 'writes-or-runs';
    if (cmd === '{') continue;
    if ('#aicrR'.includes(cmd)) {
      // The rest of the line is the command's text or file name; only the text of a, i and c goes on after a backslash.
      while (i < n && s.charAt(i) !== '\n') i += s.charAt(i) === '\\' && 'aic'.includes(cmd) ? 2 : 1;
      i = Math.min(i, n);
      continue;
    }
    if (cmd === 's' || cmd === 'y') {
      if (i === n || at(i, '\n\\')) return 'unread';
      const d = s.charAt(i);
      i = past(i + 1, d);
      i = i < 0 ? i : past(i, d);
      if (i < 0) return 'unread';
      while (cmd === 's' && at(i, 'gpiImM0123456789we \t')) {
        if (at(i, 'we')) return 'writes-or-runs';
        i++;
      }
    } else if (':btT'.includes(cmd)) {
      while (at(i, ' \t')) i++;
      while (i < n && !at(i, ' \t\n;')) i++;
    } else if ('qQlL'.includes(cmd)) {
      while (at(i, '0123456789 \t')) i++;
    } else if (!'}=dDgGhHnNpPxzF'.includes(cmd)) {
      return 'unread';
    }
    while (at(i, ' \t')) i++;
    if (i < n && !at(i, '\n;}#')) return 'unread';
  }
}

const sed: CommandRule = {
  note: 'no -i/--in-place, no -f/--file, and no w, W or e in the script (unless --sandbox)',
  constrained: true,
  check: (args) => {
    const out = forbiddenParts(args, { short: 'if', long: ['in-place', 'file'] }, 'efl', 'i').map((p) =>
      base(p, say('rule.sedOption', { option: p })),
    );
    if (args.some((a) => namesOneOf(longName(a.text) ?? '', ['sandbox']))) return out;
    for (const script of sedScripts(args)) {
      const reads = sedReads(script);
      // Where the shell expands something, the text need not be sed's syntax yet.
      const asks = reads === 'writes-or-runs' || (reads === 'unread' && out.length === 0 && !args.some((a) => (a as Partial<ShellWord>).dollar)) || SED_WRITE_OR_RUN.test(script);
      if (asks) out.push(base(script, say('rule.sedScript')));
    }
    return out;
  },
};

/** What makes an awk program more than a read: a command it runs, a line it reads from one, a file it writes, the environment. */
const AWK_RUNS = /system|getline|[|>]|ENVIRON|@load|@include|@\s*[A-Za-z_][A-Za-z0-9_]*\s*\(/;

const awk = (name: string): CommandRule => ({
  note: 'no -f/--file, -i/--include, -l/--load, -E/--exec, -o/--pretty-print, -p/--profile, -d/--dump-variables, -D/--debug, -W; no system, getline, | , > or ENVIRON in the program',
  constrained: true,
  check: (args) => [
    ...forbiddenParts(args, { short: 'fiEl', long: ['file', 'include', 'load', 'exec'] }, 'fFvilEW', 'opdD').map((p) =>
      base(p, say('rule.programFile', { name, option: p })),
    ),
    // -o, -p and -d write a file, -D starts the debugger, and -W is the long option written after it (-W profile=x is --profile=x).
    ...forbiddenParts(args, { short: 'opdDW', long: ['pretty-print', 'profile', 'dump-variables', 'debug'] }, 'fFvilEeW', 'opdD').map((p) =>
      base(p, say('rule.optionWrites', { name, option: p })),
    ),
    ...args.flatMap((a) => {
      const m = AWK_RUNS.exec(a.text);
      return m ? [base(m[0], say('rule.programDoes', { name, part: m[0] }))] : [];
    }),
  ],
});

const jq: CommandRule = {
  note: 'no -f/--from-file, and nothing that reads the environment (env, $ENV)',
  constrained: true,
  check: (args) => [
    ...forbiddenParts(args, { short: 'f', long: ['from-file'] }, 'fL').map((p) => base(p, say('rule.jqOption', { option: p }))),
    ...args.flatMap((a) => (/\benv\b|\$ENV/.test(a.text) ? [base(a.text, say('rule.jqEnv'))] : [])),
  ],
};

/**
 * ⚠ **The fixed list** (ADR i0qt3s §2 (3)): the only commands that run without asking — reading files, listing,
 * searching, process and disk state, a repository's status, log and diff — each with the constraints on its arguments.
 * The name must be exactly the key (no path: `/bin/ls` is asked). Adding a command here is a code change reviewed as
 * one; nothing else — no server, no conversation, no setting — widens it.
 *
 * Constraints beyond the bare name, where an option of an otherwise read-only command writes or runs something:
 * - `sort` no `-o`/`--output` (writes a file) and no `--compress-program` (runs one) · `uniq` at most one file
 * - `rg` no `--pre`/`--pre-glob` (runs a program per file) and no `--hostname-bin` (runs one) · `find` none of {@link FIND_ACTIONS}
 * - `top` only with `-b` · `journalctl` none of {@link JOURNALCTL_WRITES} · `systemctl`, `git`, `docker` read subcommands only,
 *   `systemctl` with no `-H`/`--host` (connects to another server)
 * - `file` no `-C`/`--compile` (writes a `.mgc`) · `tree` no `-o` (writes its output) or `-R` (writes one per directory)
 * - `date` no `-s`/`--set` and no time argument · `hostname` no name, no `-F`/`-b`
 * - `sed` no `-i` or `-f`, and no `w`/`W`/`e` in its script · `awk` no program file, no option that writes one, and no `system`, `getline`, `|`, `>`
 *   or `ENVIRON` · `jq` no program file, and nothing reading the environment (ADR rq4vj8)
 * Long options match by prefix (`--out` is `--output` to getopt and git).
 */
export const READ_ONLY_COMMANDS: ReadonlyMap<string, CommandRule> = new Map<string, CommandRule>([
  ...(['ls', 'cat', 'head', 'tail', 'wc', 'stat', 'du', 'df', 'free', 'uptime', 'whoami', 'id', 'uname', 'pwd', 'ps', 'pgrep'] as const).map(
    (n) => [n, plain()] as const,
  ),
  ...(['realpath', 'readlink', 'basename', 'dirname', 'md5sum', 'sha1sum', 'sha256sum', 'cmp', 'diff', 'cut', 'grep', 'egrep', 'fgrep'] as const).map(
    (n) => [n, plain()] as const,
  ),
  ...(['cd', 'echo', 'tr', 'paste'] as const).map((n) => [n, plain()] as const),
  ['sed', sed],
  ...(['awk', 'gawk', 'mawk', 'nawk'] as const).map((n) => [n, awk(n)] as const),
  ['jq', jq],
  ['file', forbidding('file', 'no -C/--compile', { short: 'C', long: ['compile'] }, 'eFfmP')],
  ['tree', forbidding('tree', 'no -o, no -R', { short: 'oR' })],
  ['sort', forbidding('sort', 'no -o/--output, no --compress-program', { short: 'o', long: ['output', 'compress-program'] }, 'ktoST')],
  ['rg', forbidding('rg', 'no --pre/--pre-glob, no --hostname-bin', { long: ['pre', 'pre-glob', 'hostname-bin'] })],
  ['find', forbidding('find', `none of ${FIND_ACTIONS.join(' ')}`, { words: FIND_ACTIONS })],
  ['journalctl', forbidding('journalctl', `none of ${JOURNALCTL_WRITES.map((n) => '--' + n).join(' ')}`, { long: JOURNALCTL_WRITES })],
  ['uniq', uniq],
  ['date', date],
  ['hostname', hostname],
  ['top', top],
  ['systemctl', systemctl],
  ['git', git],
  ['docker', docker],
]);

/** openssl's words read one by one: options that stand alone, options that take a value, and nothing else. */
function opensslOptions(sub: string, args: readonly Word[], alone: RegExp, valued: RegExp, value: (option: string, v: string) => boolean): VerdictReason[] {
  const out: VerdictReason[] = [];
  for (let i = 0; i < args.length; i++) {
    const w = args[i]!.text;
    if (alone.test(w)) continue;
    const v = valued.test(w) ? args[++i] : undefined;
    if (v === undefined || !value(w, v.text)) out.push(base(v?.text ?? w, say('rule.opensslOption', { sub })));
  }
  return out;
}

const X509_ALONE =
  /^-(noout|text|subject|issuer|dates|startdate|enddate|serial|fingerprint|sha1|sha256|sha384|sha512|md5|pubkey|modulus|purpose|email|ocsp_uri|hash|subject_hash|issuer_hash)$/;
const X509_VALUED = /^-(in|inform|nameopt|certopt|ext|checkend|checkhost|checkemail|checkip)$/;
const S_CLIENT_ALONE = /^-(showcerts|status|brief|verify_return_error|tls1|tls1_1|tls1_2|tls1_3|no_tls1|no_tls1_1|no_tls1_2|no_tls1_3|4|6)$/;
const S_CLIENT_VALUED = /^-(connect|servername|alpn|starttls|verify|verify_hostname|CAfile|CApath|cipher|ciphersuites)$/;
const LOCAL_PORT = /^(localhost|127\.0\.0\.1|\[::1\]):[0-9]+$/;

const openssl: CommandRule = {
  note: 'version, x509 with -noout, or s_client to localhost, each with only the options that show something',
  constrained: true,
  check: subcommand('openssl', ['version', 'x509', 's_client'], (sub, rest) => {
    if (sub === 'version') return opensslOptions(sub, rest, /^-[abdefopv]$/, /^$/, () => false);
    if (sub === 'x509') {
      // A file named like a URI is opened through a store or an engine.
      const out = opensslOptions(sub, rest, X509_ALONE, X509_VALUED, (o, v) => o !== '-in' || !/^[A-Za-z][A-Za-z0-9+.-]*:/.test(v));
      return rest.some((a) => a.text === '-noout') ? out : [...out, base('x509', say('rule.opensslX509'))];
    }
    const out = opensslOptions(sub, rest, S_CLIENT_ALONE, S_CLIENT_VALUED, (o, v) => o !== '-connect' || LOCAL_PORT.test(v));
    return rest.some((a) => a.text === '-connect') ? out : [...out, base('s_client', say('rule.opensslConnect'))];
  }),
};

const sshKeygen: CommandRule = {
  note: 'only -l, with -f, -E and -v',
  constrained: true,
  check: (args) => {
    const out: VerdictReason[] = [];
    let shows = false;
    for (let i = 0; i < args.length; i++) {
      const w = args[i]!.text;
      const letters = shortLetters(w, 'fE');
      if (letters == null || letters.some((c) => !'lvfE'.includes(c))) {
        out.push(base(w, say('rule.sshKeygenOption', { option: w })));
        continue;
      }
      shows ||= letters.includes('l');
      if ('fE'.includes(letters[letters.length - 1]!) && w.length === letters.length + 1) i++;
    }
    return shows ? out : [...out, base('ssh-keygen', say('rule.sshKeygen'))];
  },
};

/**
 * Commands that only show something in some of their uses, by an allow-list of those uses. Read by the line of reads alone:
 * an internal box judges the same names by its ask list.
 */
const SHOWS_IN_PART: ReadonlyMap<string, CommandRule> = new Map<string, CommandRule>([
  [
    'command',
    {
      note: 'only -v or -V',
      constrained: true,
      check: (args) =>
        /^-[vV]$/.test(args[0]?.text ?? '') && !args.slice(1).some((a) => a.text.startsWith('-'))
          ? []
          : [base('command', say('rule.commandV'))],
    },
  ],
  ['ss', forbidding('ss', 'no -K/--kill, no -D/--diag', { short: 'KD', long: ['kill', 'diag'] }, 'fAFN')],
  ['ssh-keygen', sshKeygen],
  ['openssl', openssl],
]);

function oncePerPart(reasons: readonly VerdictReason[]): VerdictReason[] {
  const seen = new Set<string>();
  return reasons.filter((r) => !seen.has(r.part) && (seen.add(r.part), true));
}

// ---------------------------------------------------------------- an internal box: the ask list (ADR rq4vj8)

/** One word as the internal reader keeps it. */
interface ShellWord extends Word {
  /** A `$` expansion outside single quotes: what it becomes is the server's. */
  dollar: boolean;
  /** An expansion begins the word, or one is outside quotes (word splitting): it may become an option, or several words. */
  open: boolean;
  /** An unquoted `{…}` bash expands — `{a,b}`, `{1..3}` (brace expansion). */
  brace: boolean;
  /** The variables it expands by name; an empty name for a form the rules do not read (`${x:=…}`, `${!x}`, `${x@P}`). */
  vars: string[];
}

interface Redirect {
  /** The operator, with the descriptor written before it (`2>`, `>>`, `&>`, `>&`, `<`, `<<<`, `<<`, `<<-`). */
  op: string;
  target: ShellWord | null;
  /** A here-document's body as its command reads it, when nothing in it expands (ADR wrbd47, ADR dehdgh). */
  body?: string;
}

interface SimpleCommand {
  words: ShellWord[];
  redirects: Redirect[];
  /** The one simple command piped straight into it; absent when a group, or nothing, is. */
  fedBy?: SimpleCommand;
  /** The `}` or `)` that closed a group just before it: redirections with no words are that group's. */
  closes?: string;
}

type ShellRead = { ok: true; commands: SimpleCommand[]; substitutions: string[]; background: boolean } | { ok: false; reasons: VerdictReason[] };

const SUBST_WHY = (): string => say('rule.commandSub');
const PROC_SUBST_WHY = (): string => say('rule.processSub');
const HEREDOC_OPEN_WHY = (): string => say('rule.heredocOpen');
const HEREDOC_IN_SUBST_WHY = (): string => say('rule.heredocSub');
const TRAILING_BACKSLASH_WHY = (): string => say('rule.backslashEnd');
const EXPANDS_WHY = (): string => say('rule.expandingArg');
const NAME_EXPANDS_WHY = (): string => say('rule.expandingName');
const ENV_PREFIX_WHY = (): string => say('rule.envPrefix');
const WRITE_REDIRECT_WHY = (): string => say('rule.redirect');
const DEEP_WHY = (): string => say('rule.tooDeep');

const BACKGROUND_WHY = (): string => say('rule.background');
const STRAY_BRACE_WHY = (): string => say('rule.loneBrace');
const OLD_ARITHMETIC_WHY = (): string => say('rule.oldArithmetic');
const ANSI_QUOTE_WHY = (): string => say('rule.dollarQuote');
/** What may stand before a `{` that opens a group. */
const BEFORE_GROUP = new Set(['!', 'if', 'then', 'else', 'elif', 'do', 'while', 'until', 'time', 'coproc', '-p']);

const isParamStart = (c: string | undefined) => c != null && /[A-Za-z_0-9@*#?!$-]/.test(c);

/** `$x`, `${x}`, or `${x}` less a literal prefix or suffix (`${x#pre}`, `${x%.log}`). */
const NAMED_EXPANSION = /^\$(?:([A-Za-z_][A-Za-z0-9_]*)|\{([A-Za-z_][A-Za-z0-9_]*)(?:(?:##?|%%?)[^$`'"\\{}]*)?\})/;
/** The variable a `$` at `cs[i]` expands: null for one that names none (`$?`, `$1`, `$'…'`), empty for a form the rules do not read. */
function expandedName(cs: readonly string[], i: number): string | null {
  if (!/[A-Za-z_{]/.test(cs[i + 1] ?? '')) return null;
  const m = NAMED_EXPANSION.exec(cs.slice(i, i + 200).join(''));
  return m == null ? '' : (m[1] ?? m[2]!);
}

/**
 * Whether a word, as written, has a brace bash expands (ADR b9rx4e): an unquoted `{…}` holding an unquoted `,` or `..`
 * (`{a,b}`, `{1..3}`). `{{.Names}}` and `%{http_code}` reach the command as written. True when the word has what this
 * does not follow — an unclosed quote, a `${` or `$(` with no end.
 */
function bracesExpand(raw: string): boolean {
  const cs = [...raw];
  let shape = '';
  for (let i = 0; i < cs.length; i++) {
    const ch = cs[i]!;
    let end = i;
    if (ch === '\\') end = i + 1;
    else if (ch === "'") end = cs.indexOf("'", i + 1);
    else if (ch === '"') {
      end = i + 1;
      while (end < cs.length && cs[end] !== '"') end += cs[end] === '\\' ? 2 : 1;
      if (end >= cs.length) end = -1;
    } else if (ch === '$' && cs[i + 1] === '{') end = cs.indexOf('}', i);
    else if (ch === '$' && cs[i + 1] === '(') return true;
    else {
      shape += ch;
      continue;
    }
    if (end < 0) return true;
    shape += '_';
    i = end;
  }
  const open: number[] = [];
  for (let i = 0; i < shape.length; i++) {
    if (shape[i] === '{') open.push(i);
    else if (shape[i] === '}' && open.length > 0 && /,|\.\./.test(shape.slice(open.pop()! + 1, i))) return true;
  }
  return false;
}

/**
 * The line of an internal box being judged, whole. Null — a customer server's line, the read-only list, a script's
 * content — reads only the `$(…)` that holds no other substitution between quotes or backquotes (ADR k7mx2r).
 */
let boxLine: string | null = null;

function readingBoxLine<T>(line: string | null, run: () => T): T {
  const outer = boxLine;
  boxLine = line;
  try {
    return run();
  } finally {
    boxLine = outer;
  }
}

const MAX_NESTED = 8;

/**
 * The closing parenthesis of a command or process substitution, `cs[start]` being the first character of its code (ADR ks4p2m);
 * null when the rules do not delimit it with certainty — arithmetic (`$((`), a comment, a `case` (whose patterns close
 * parentheses), a here-document, or no closing one; but on an internal box a backquote or a double-quoted string holding
 * another substitution too.
 */
function substitutionEnd(cs: readonly string[], start: number, nested = 0): number | null {
  if (cs[start] === '(') return null;
  let depth = 1;
  for (let i = start; i < cs.length; i++) {
    const ch = cs[i]!;
    if (ch === '\\') {
      i++;
      continue;
    }
    if (ch === "'") {
      const end = cs.indexOf("'", i + 1);
      if (end < 0) return null;
      i = end;
      continue;
    }
    if (ch === '"') {
      let j = i + 1;
      for (; j < cs.length && cs[j] !== '"'; j++) {
        if (cs[j] === '\\') j++;
        else if (cs[j] === '`' || (cs[j] === '$' && cs[j + 1] === '(')) {
          const end = spanEnd(cs, j, nested + 1);
          if (end == null) return null;
          j = end;
        }
      }
      if (j >= cs.length) return null;
      i = j;
      continue;
    }
    if (ch === '`') {
      const end = spanEnd(cs, i, nested + 1);
      if (end == null) return null;
      i = end;
      continue;
    }
    if (ch === '#') return null;
    if (ch === '<' && cs[i + 1] === '<') {
      if (cs[i + 2] !== '<') return null;
      i += 2;
      continue;
    }
    if (ch === '(') depth++;
    else if (ch === ')' && --depth === 0) return /(^|[\s;&|(])case(?=[\s;&|)]|$)/.test(cs.slice(start, i).join('')) ? null : i;
  }
  return null;
}

/** The last character of the backquoted code, `$((…))` or `$(…)` that begins at `cs[i]`; null as {@link substitutionEnd}. */
function spanEnd(cs: readonly string[], i: number, nested: number): number | null {
  if (boxLine == null || nested > MAX_NESTED) return null;
  if (cs[i] === '`') {
    // The first one no backslash is before ends it, whatever quotes the code holds.
    for (let j = i + 1; j < cs.length; j++) {
      if (cs[j] === '\\') j++;
      else if (cs[j] === '`') return j;
    }
    return null;
  }
  return cs[i + 2] === '(' ? arithmeticEnd(cs, i, nested) : substitutionEnd(cs, i + 2, nested);
}

/** The last `)` of the `$((…))` at `cs[i]`, when it holds only numbers, names, operators and substitutions; null otherwise. */
function arithmeticEnd(cs: readonly string[], i: number, nested: number): number | null {
  let depth = 0;
  for (let j = i + 3; j < cs.length; j++) {
    const ch = cs[j]!;
    if (ch === '`' || (ch === '$' && cs[j + 1] === '(')) {
      const end = spanEnd(cs, j, nested + 1);
      if (end == null) return null;
      j = end;
    } else if (ch === '$') {
      const m = /^\$(\{[A-Za-z_][A-Za-z0-9_]*\}|[A-Za-z0-9_?#$!])/.exec(cs.slice(j, j + 200).join(''));
      if (m == null) return null;
      j += m[0].length - 1;
    } else if (ch === '(') {
      if (cs[j - 1] === '<' || cs[j - 1] === '>') return null;
      depth++;
    } else if (ch === ')') {
      if (depth === 0) return cs[j + 1] === ')' ? j + 1 : null;
      depth--;
    } else if (!/[0-9A-Za-z_ \t\n+*\/%<>=!&|^~?:,-]/.test(ch)) return null;
  }
  return null;
}

/** The code between the backquotes at `cs[i]` and `cs[end]`, as the shell runs it; null where shells read a quote in it differently. */
function backquoted(cs: readonly string[], i: number, end: number, quoted: boolean): string | null {
  let code = '';
  for (let j = i + 1; j < end; j++) {
    const ch = cs[j]!;
    if (ch === '"' && quoted) return null;
    if (ch !== '\\') {
      code += ch;
      continue;
    }
    const next = cs[++j]!;
    if (next === '"' || next === '\n') return null;
    code += '$`\\'.includes(next) ? next : ch + next;
  }
  return code;
}

/** Whether a line holds, quoted or not, an array subscript with a substitution in it: arithmetic that reads it back as a value runs that code. */
function subscriptRuns(line: string): boolean {
  let left = line.replace(/(^|[ \t\n;&|(!])\[\[?(?=[ \t\n])/g, '$1');
  // Only a subscript with nothing quoted in it ends where it seems to: bash passes over a `]` that is quoted or in a `${…}`.
  for (let before = ''; before !== left; ) {
    before = left;
    left = left.replace(/\[[^[\]'"\\{}()`$]*(?:\$(?:\{[A-Za-z0-9_]+\}|(?!\{))[^[\]'"\\{}()`$]*)*\]/g, '');
  }
  return /\[[^]*(\$\(|`)/.test(left.replace(/['"\\]/g, ''));
}

/**
 * The code of each substitution in the `$((…))` from `cs[i]` to `cs[end]`; null when one is not read, a value in it may
 * hold code, or it names a variable that picks what runs, which it could set.
 */
function arithmeticCode(cs: readonly string[], i: number, end: number): string[] | null {
  const out: string[] = [];
  let valued = false;
  let own = '';
  for (let j = i + 3; j < end - 1; j++) {
    if (/[A-Za-z_$`]/.test(cs[j]!)) valued = true;
    if (cs[j] !== '`' && !(cs[j] === '$' && cs[j + 1] === '(')) {
      own += cs[j];
      continue;
    }
    own += ' ';
    const to = spanEnd(cs, j, 0);
    if (to == null) return null;
    const code = cs[j] === '`' ? backquoted(cs, j, to, true) : cs[j + 2] === '(' ? arithmeticCode(cs, j, to) : cs.slice(j + 2, to).join('');
    if (code == null) return null;
    out.push(...(typeof code === 'string' ? [code] : code));
    j = to;
  }
  if (own.split(/[^A-Za-z0-9_]+/).some((name) => PICKS_PROGRAM.test(name))) return null;
  return valued && subscriptRuns(boxLine!) ? null : out;
}

/**
 * Reads a command line the way a POSIX shell would, far enough to find every command it runs: words (quotes removed,
 * backslash escapes and line continuations applied, expansions marked), the redirections of each, and the commands, cut
 * at `|`, `||`, `&&`, `;`, `&`, a newline, `(`, `)` and a lone `{` or `}`. A comment is dropped. The code of a command
 * substitution it can delimit is kept apart, to be judged as a line of its own, and its result marked as an expansion.
 * A here-document's body is read after the line that opens it, up to its delimiter, and kept on its redirection when the
 * shell expands nothing in it (ADR wrbd47).
 * It refuses what it does not read: any other command substitution, a here-document with no end or a multi-line
 * substitution on its line, an unclosed quote, an invisible character. Backquotes, `$((…))` and `<(…)` are read on an
 * internal box only ({@link boxLine}); `>(…)` nowhere.
 */
function readShell(command: string): ShellRead {
  const reasons: VerdictReason[] = [];
  const seen = new Set<string>();
  const refuse = (part: string, why: string) => {
    if (seen.has(part)) return;
    seen.add(part);
    reasons.push(base(part, why));
  };
  const cs = [...command];
  const commands: SimpleCommand[] = [];
  let simple: SimpleCommand = { words: [], redirects: [] };
  let cur: ShellWord | null = null;
  let braceOpen = false;
  let pending: Redirect | null = null;
  /** The here-documents of the current line, in order: their bodies follow its newline. */
  let heredocs: Redirect[] = [];
  const isHeredoc = (r: Redirect) => /^[0-9]*<<-?$/.test(r.op);
  const word = (): ShellWord => (cur ??= { text: '', raw: '', glob: false, dollar: false, open: false, brace: false, vars: [] });
  let background = false;
  const endCommand = () => {
    if (pending != null) {
      if (isHeredoc(pending)) refuse('<<', HEREDOC_OPEN_WHY());
      simple.redirects.push(pending);
    }
    pending = null;
    if (simple.words.length > 0 || simple.redirects.length > 0) commands.push(simple);
    simple = { words: [], redirects: [] };
  };
  const endWord = () => {
    const w = cur;
    cur = null;
    const brace = braceOpen;
    braceOpen = false;
    if (w == null) return;
    // Where a quote inside a substitution ends is not what `bracesExpand` follows.
    w.brace = brace && (bracesExpand(w.raw) || (boxLine != null && /`|<\(|"[^"]*\$\([^")]*"/.test(w.raw)));
    if (pending != null) {
      pending.target = w;
      simple.redirects.push(pending);
      if (isHeredoc(pending)) heredocs.push(pending);
      pending = null;
      return;
    }
    if (w.raw === '{' || w.raw === '}') {
      // Only where a command begins is it the shell's; anywhere else it is an argument, and the command goes on after it.
      if (simple.words[0]?.raw !== 'function' && !simple.words.every((b) => BEFORE_GROUP.has(b.raw))) refuse(w.raw, STRAY_BRACE_WHY());
      endCommand();
      if (w.raw === '}') simple.closes = w.raw;
      return;
    }
    simple.words.push(w);
  };
  const expansion = (w: ShellWord, quoted: boolean, name: string | null = null) => {
    w.dollar = true;
    if (name != null) w.vars.push(name);
    if (!quoted || w.text === '') w.open = true;
  };
  const substitutions: string[] = [];
  /** A substitution from `cs[i]` to `cs[end]`: the code it runs is kept, its result is an expansion. */
  const substitution = (w: ShellWord, end: number, codes: readonly string[]) => {
    const text = cs.slice(i, end + 1).join('');
    if (heredocs.length > 0 && text.includes('\n')) refuse(text.startsWith('`') ? '`' : text.slice(0, 2), HEREDOC_IN_SUBST_WHY());
    substitutions.push(...codes);
    w.raw += text;
    w.text += text;
    i = end + 1;
  };
  /** Reads the backquote or `$(` at `cs[i]`; false when it is not read. */
  const substituted = (quoted: boolean): boolean => {
    const plain = cs[i] === '$' && cs[i + 2] !== '(';
    const end = plain ? substitutionEnd(cs, i + 2) : spanEnd(cs, i, 0);
    if (end == null) return false;
    const code = plain ? cs.slice(i + 2, end).join('') : cs[i] === '`' ? backquoted(cs, i, end, quoted) : arithmeticCode(cs, i, end);
    if (code == null) return false;
    const w = word();
    expansion(w, quoted);
    substitution(w, end, typeof code === 'string' ? [code] : code);
    return true;
  };
  /**
   * The bodies of the line's here-documents, from `cs[i]`: each up to a line that is its delimiter (leading tabs
   * stripped for `<<-`). A body is kept only when the shell expands nothing in it; one with no such line is refused.
   */
  const heredocBodies = () => {
    for (const h of heredocs) {
      const d = h.target!;
      const strip = h.op.endsWith('-');
      let body = '';
      let closed = false;
      while (i < cs.length) {
        let e = cs.indexOf('\n', i);
        if (e < 0) e = cs.length;
        const chars = cs.slice(i, e);
        i = e + 1;
        for (const c of chars) if (c !== '\t' && /[\p{Cc}\p{Cf}]/u.test(c)) refuse('\\u{' + c.codePointAt(0)!.toString(16) + '}', INVISIBLE_WHY());
        const line = strip ? chars.join('').replace(/^\t+/, '') : chars.join('');
        if (line === d.text) {
          closed = true;
          break;
        }
        body += line + '\n';
      }
      if (!closed) refuse('<<', HEREDOC_OPEN_WHY());
      // Without quotes the shell expands the body — one holding nothing it expands reaches the command as written.
      if (!d.dollar && (/['"\\]/.test(d.raw) || !/[$`\\]/.test(body))) h.body = body;
    }
    heredocs = [];
  };
  let quote: "'" | '"' | null = null;
  /** The open single quote is a `$'`. */
  let ansi = false;
  /** Where the last unquoted `$` before a quote stands. */
  let dollarAt = -1;
  let i = 0;
  while (i < cs.length) {
    const ch = cs[i]!;
    const next = cs[i + 1];
    if (ch !== '\t' && ch !== '\n' && /[\p{Cc}\p{Cf}]/u.test(ch)) {
      refuse('\\u{' + ch.codePointAt(0)!.toString(16) + '}', INVISIBLE_WHY());
      i++;
      continue;
    }
    if (quote === "'") {
      const w = word();
      if (ansi && ch === '\\' && (next === "'" || next === '\\')) {
        if (next === "'") refuse("$'", ANSI_QUOTE_WHY());
        w.raw += ch + next;
        w.text += ch + next;
        i += 2;
        continue;
      }
      w.raw += ch;
      if (ch === "'") quote = null;
      else w.text += ch;
      i++;
      continue;
    }
    if (quote === '"') {
      const w = word();
      if (ch === '"') {
        w.raw += ch;
        quote = null;
        i++;
        continue;
      }
      if (ch === '\\' && next != null && '$`"\\\n'.includes(next)) {
        w.raw += ch + next;
        if (next !== '\n') w.text += next;
        i += 2;
        continue;
      }
      const substitutes = ch === '`' || (ch === '$' && next === '(');
      if (substitutes && substituted(true)) continue;
      if (substitutes) refuse(ch === '`' ? '`' : '$(', SUBST_WHY());
      else if (ch === '$' && next === '[') refuse('$[', OLD_ARITHMETIC_WHY());
      else if (ch === '$' && (isParamStart(next) || next === '{')) expansion(w, true, expandedName(cs, i));
      w.raw += ch;
      w.text += ch;
      i++;
      continue;
    }
    if (ch === ' ' || ch === '\t') {
      endWord();
      i++;
      continue;
    }
    if (ch === '\n') {
      endWord();
      endCommand();
      i++;
      heredocBodies();
      continue;
    }
    if (ch === '#' && cur == null) {
      while (i < cs.length && cs[i] !== '\n') i++;
      continue;
    }
    if (ch === '\\') {
      if (next == null) {
        refuse('\\', TRAILING_BACKSLASH_WHY());
        i++;
        continue;
      }
      if (next !== '\n') {
        const w = word();
        w.raw += ch + next;
        w.text += next;
      }
      i += 2;
      continue;
    }
    if (ch === "'" || ch === '"') {
      quote = ch;
      ansi = ch === "'" && cs[i - 1] === '$' && dollarAt === i - 1;
      word().raw += ch;
      i++;
      continue;
    }
    if (ch === '`' || (ch === '$' && next === '(')) {
      if (substituted(false)) continue;
      refuse(ch === '`' ? '`' : '$(', SUBST_WHY());
      i++;
      continue;
    }
    if (ch === '$' && next === '{') {
      const w = word();
      expansion(w, false, expandedName(cs, i));
      let j = i;
      let text = '';
      while (j < cs.length && cs[j] !== '}') text += cs[j++];
      if (j >= cs.length) {
        refuse('${', UNCLOSED_WHY());
        i = j;
        continue;
      }
      text += '}';
      if (text.includes('$(') || text.includes('`')) refuse('$(', SUBST_WHY());
      if (boxLine != null && /[<>]\(/.test(text)) refuse('<(', PROC_SUBST_WHY());
      w.raw += text;
      w.text += text;
      i = j + 1;
      continue;
    }
    if (ch === '$' && next === '[') refuse('$[', OLD_ARITHMETIC_WHY());
    if (ch === '$' && (isParamStart(next) || next === "'" || next === '"')) {
      dollarAt = i;
      expansion(word(), false, expandedName(cs, i));
    }
    if (ch === '|') {
      endWord();
      const feeds = simple;
      endCommand();
      if (next !== '|' && feeds.words.length > 0) simple.fedBy = feeds;
      i += next === '|' || next === '&' ? 2 : 1;
      continue;
    }
    if (ch === ';') {
      endWord();
      endCommand();
      i += next === ';' ? 2 : 1;
      continue;
    }
    if (ch === '&') {
      endWord();
      if (next === '>') {
        const op = cs[i + 2] === '>' ? '&>>' : '&>';
        pending = { op, target: null };
        i += op.length;
        continue;
      }
      endCommand();
      if (next !== '&') background = true;
      i += next === '&' ? 2 : 1;
      continue;
    }
    if (ch === '(' || ch === ')') {
      endWord();
      endCommand();
      if (ch === ')') simple.closes = ch;
      i++;
      continue;
    }
    if (ch === '<' || ch === '>') {
      // A descriptor written right before the operator is the redirection's, not a word.
      let fd = '';
      const joined = cur != null;
      if (cur != null && /^[0-9]+$/.test((cur as ShellWord).raw)) {
        fd = (cur as ShellWord).raw;
        cur = null;
      } else endWord();
      if (next === '(') {
        const file = pending as Redirect | null;
        const end = boxLine == null || ch === '>' || joined || (file != null && isHeredoc(file)) ? null : substitutionEnd(cs, i + 2);
        if (end != null) {
          // The name of a pipe (`/dev/fd/63`): one word, never an option.
          const w = word();
          w.dollar = true;
          substitution(w, end, [cs.slice(i + 2, end).join('')]);
          continue;
        }
        refuse(ch + '(', PROC_SUBST_WHY());
        i += 2;
        continue;
      }
      let op: string = ch;
      let j = i + 1;
      if (ch === '<') {
        if (cs[j] === '<' && cs[j + 1] === '<') {
          op = '<<<';
          j += 2;
        } else if (cs[j] === '<') {
          op = cs[j + 1] === '-' ? '<<-' : '<<';
          j += op.length - 1;
        } else if (cs[j] === '>' || cs[j] === '&') op += cs[j++];
      } else if (cs[j] === '>' || cs[j] === '|' || cs[j] === '&') op += cs[j++];
      pending = { op: fd + op, target: null };
      i = j;
      continue;
    }
    const w = word();
    if (ch === '*' || ch === '?' || ch === '[' || ch === ']') w.glob = true;
    if (ch === '{') braceOpen = true;
    w.raw += ch;
    w.text += ch;
    i++;
  }
  if (quote != null) refuse(quote, UNCLOSED_WHY());
  endWord();
  endCommand();
  if (heredocs.length > 0) refuse('<<', HEREDOC_OPEN_WHY());
  if (reasons.length > 0) return { ok: false, reasons };
  return { ok: true, commands, substitutions, background };
}

/**
 * A file directly under `/tmp`, named literally — where an agent keeps its own logs (ADR tw8cxi). Only directly under
 * it: there the kernel does not follow a link another account planted; a directory below has no such guard.
 */
const TMP_FILE = /^\/tmp\/(?!\.\.?$)[^/]+$/;

/** A file a write keeps nothing in: thrown away, or named literally directly under `/tmp` (ADR tw8cxi). */
const discardedOrTmp = (w: ShellWord | null): boolean =>
  w != null && !w.dollar && !w.open && !w.glob && !w.brace && (['/dev/null', '/dev/stdout', '/dev/stderr'].includes(w.text) || TMP_FILE.test(w.text));

/**
 * A path with a component named `tmp` — `/tmp/x`, `tmp/x`, `-chdir=/tmp`, `@/tmp/v.yml` — or a variable that usually
 * holds one. What is there may be a file written unasked (ADR tw8cxi), so a command that could run or read it is asked.
 */
const TMP_PATH = /(^|[/=@:,'"([])tmp($|[/,:'")\]])/;
const TMP_VAR = /\$\{?(TMPDIR|TMP|TEMP|TEMPDIR)\b/;
const namesTmpPath = (text: string): boolean => text.split(/\s+/).some((t) => TMP_PATH.test(t));
const mentionsTmp = (w: ShellWord | null | undefined): boolean => w != null && (namesTmpPath(w.text) || TMP_VAR.test(w.raw));

const TMP_WHY = (): string => say('rule.tmp');

// ---------------------------------------------------------------- a file a command writes in the start directory (ADR n6wq3f)

/** Where the line being judged runs, and so may write unasked. Null — no start directory, or `HOME` or `CDPATH` set in the line — every write is asked. */
interface Place {
  start: string;
  /** Every directory a command of the line may run in, as written; null when the rules do not know them all. */
  dirs: readonly string[] | null;
  /** The line takes something from elsewhere with curl. */
  fetches: boolean;
  /** The file names the line gives a shell to run, or runs by a path. */
  runs: ReadonlySet<string>;
  /** The words by which the line gives a file to any other program that may run it; `''` for one the shell decides. */
  given: readonly string[];
  /** The here-document the command being judged takes, when its body is read. */
  stdin?: string;
}
// Set for its own run by `judgeCommand` and by each line inside a line, as `trustedOrgs` is.
let place: Place | null = null;

function placed<T>(p: Place | null, run: () => T): T {
  const outer = place;
  place = p;
  try {
    return run();
  } finally {
    place = outer;
  }
}

/**
 * A file an unasked command writes. `entry`: the name itself is what changes, a link there not followed. `by`: which of the
 * line's commands writes it.
 */
export interface WrittenFile {
  path: string;
  /** The directory it is judged in: the start directory, or the one a `cd` of the line names. */
  dir: string;
  entry: boolean;
  by: number;
}
let written: WrittenFile[] = [];
let writer = 0;

/** The path a word names when nothing in it is the shell's to decide; null otherwise, a `~` that is not the home's included. */
function literalPath(w: ShellWord | null | undefined): string | null {
  if (w == null || w.dollar || w.open || w.glob || w.brace || w.text === '' || /\p{Cc}/u.test(w.text)) return null;
  return w.text.startsWith('~') && w.raw !== '~' && !w.raw.startsWith('~/') ? null : w.text;
}
const fileName = (path: string): string => path.replace(/\/+$/, '').replace(/^.*\//s, '');

/** Every place a path may be: itself, or under each directory the line may be in. Null when that is not known. */
const placesOf = (path: string): readonly string[] | null =>
  /^[/~]/.test(path) ? [path] : (place?.dirs?.map((d) => `${d}/${path}`) ?? null);

/** Directories any account writes in: a link another one planted is followed there. */
const SHARED_DIR = /^\/(var\/)?tmp(\/|$)/;
const plainPath = (path: string): string => path.replace(/\/(\.?\/)+/g, '/');
export const inSharedDir = (path: string): boolean => SHARED_DIR.test(plainPath(path));

/**
 * The places a path may be, each with the directory it is judged in (ADR q8zt5d): the start directory, or — for a relative
 * path — the directory a `cd` of the line names. Null when one is in neither, or is not known. `log`: a file directly under
 * `/tmp`, reached by a `cd` there, is left out, as it is when named whole.
 */
function judgedPlaces(path: string, log = false): Pick<WrittenFile, 'path' | 'dir'>[] | null {
  if (place == null) return null;
  const { start, dirs } = place;
  const inside = (p: string, d: string) => writtenInside(p, d) && (d === start || !inSharedDir(p));
  if (/^[/~]/.test(path)) return inside(path, start) ? [{ path, dir: start }] : null;
  if (dirs == null) return null;
  const out: Pick<WrittenFile, 'path' | 'dir'>[] = [];
  for (const d of dirs) {
    const p = `${d}/${path}`;
    const dir = [start, d].find((r) => inside(p, r));
    if (dir != null) out.push({ path: p, dir });
    else if (!log || !TMP_FILE.test(plainPath(p))) return null;
  }
  return out;
}

const DATA_NAME = /\.(json|jsonl|ndjson|csv|tsv|txt|log|out|err|md|html|xml)$/i;
const UNREAD_SCRIPT_WHY = (): string => say('rule.scriptUnread');
const FETCHED_RUN_WHY = (): string => say('rule.fetchedPiped');
const FETCHED_WHY = (): string => say('rule.fetchedNamed');

/**
 * Why a file a command writes is asked, by what a push is asked for ({@link judgePath}): null when it is not known to be
 * inside the start directory or one the line enters. `content` is what it writes, absent when the rules cannot read it: then a shell script is asked,
 * and so is what the line fetches under a name that is not data's or gives to a program. `kept`: it is a file of the box under another name. `log`: {@link judgedPlaces}.
 */
function fileReasons(w: ShellWord | null, content?: string, kept = false, log = false): VerdictReason[] | null {
  const path = literalPath(w);
  const at = path == null ? null : judgedPlaces(path, log);
  if (place == null || at == null) return null;
  if (at.length === 0) return [];
  for (const p of at) {
    const why = weightyFile(plainPath(p.path));
    if (why != null) return [base(w!.raw, why)];
  }
  const run = place.runs.has(fileName(path!));
  let out: VerdictReason[] = [];
  if (content !== undefined) out = scriptReasons(path!, new TextEncoder().encode(content), run);
  else if (!kept && (run || SCRIPT_NAME.test(path!))) out = [base(w!.raw, UNREAD_SCRIPT_WHY())];
  else if (!kept && place.fetches && place.given.some((g) => g === '' || g.includes(fileName(path!)))) out = [base(w!.raw, FETCHED_RUN_WHY())];
  else if (!kept && place.fetches && !DATA_NAME.test(path!)) out = [base(w!.raw, FETCHED_WHY())];
  if (out.length === 0) written.push(...at.map((p) => ({ ...p, entry: false, by: writer })));
  return out;
}

/** The words of the command that runs: past the reserved words that begin a compound command, assignments and wrappers. */
function ranWords(words: readonly ShellWord[]): readonly ShellWord[] {
  let ws = words;
  for (let depth = 0; depth <= MAX_DEPTH; depth++) {
    while (ws.length > 0 && ['!', 'if', 'then', 'else', 'elif', 'do', 'while', 'until'].includes(ws[0]!.raw)) ws = ws.slice(1);
    while (ws.length > 0 && ASSIGNMENT.test(ws[0]!.raw)) ws = ws.slice(1);
    const wrapper = ws[0] == null ? undefined : WRAPPERS.get(fileName(ws[0].text));
    if (wrapper == null) return ws;
    const at = wrapper(ws.slice(1));
    if (typeof at !== 'number') return [];
    ws = ws.slice(1 + at);
  }
  return [];
}

/**
 * Every directory the line may be in, `from` included: whether a `cd` succeeded, was in a subshell or comes round again is not
 * followed, so each only adds. Null when one goes where the rules do not know.
 */
function lineDirs(commands: readonly SimpleCommand[], from: readonly string[]): readonly string[] | null {
  let dirs = [...from];
  for (const c of commands) {
    const [first, ...args] = ranWords(c.words);
    if (first == null) continue;
    if ((first.text === 'trap' || first.text === 'alias') && args.length > 0) return null;
    if (!CHDIRS.includes(first.text)) continue;
    const to = args.filter((a) => !/^-[LPe@]*$/.test(a.raw) || a.raw === '-').filter((a) => a.raw !== '--');
    if (first.text !== 'cd' && to.length === 0) continue;
    const path = to.length === 0 ? '~' : literalPath(to[0]);
    if (to.length > 1 || path == null || /^[-+]/.test(path) || path.split('/').includes('..')) return null;
    dirs = [...new Set([...dirs, ...(/^[/~]/.test(path) ? [path] : dirs.map((d) => `${d}/${path}`))])];
    if (dirs.length > 32) return null;
  }
  return dirs;
}

/** `HOME` or `CDPATH` named other than to read its value: `~` and `cd` may then go elsewhere. */
const MOVES_HOME = /(^|[^$A-Za-z0-9_{])(HOME|CDPATH)(?![A-Za-z0-9_])|\{(HOME|CDPATH):?=/;

/** Whether curl's words name this box alone. */
function fromItself(args: readonly ShellWord[]): boolean {
  const s = scan(args, CURL_VALUE, CURL_LONG_VALUE);
  return s.pos.length > 0 && s.pos.every((u) => LOCAL_URL.test(u.text)) && !['--url', '-x', '--proxy', '--resolve', '-K', '--config'].some((o) => s.values.has(o));
}

function fetches(read: ShellRead): boolean {
  if (!read.ok) return false;
  return (
    read.commands.some((c) => {
      const name = fileName(ranWords(c.words)[0]?.text ?? '');
      if (READ_ONLY_COMMANDS.has(name) || name === 'printf') return false;
      return c.words.some((w) => /(^|[\s/;|&(])curl(\s|$)/.test(w.text)) && !(name === 'curl' && fromItself(ranWords(c.words).slice(1)));
    }) || read.substitutions.some((code) => fetches(readShell(code)))
  );
}

/** Commands that run no file they are given, or are asked when they do; so are {@link READ_ONLY_COMMANDS} and {@link RUNS_NO_FILE}. */
const GIVEN_NO_CODE = new Set(['echo', 'printf', 'curl', 'tee', 'cp', 'mv', 'cd', 'pushd', 'popd', '[', '[[', 'for', 'case', 'select', 'function', 'fi', 'done', 'esac', '{', '}']);
const STDIN_PATH = /^(\/dev\/stdin|\/(dev|proc\/self)\/fd\/0)$/;

/** A word of python's short options whose last one takes a value, in the word or as the next: `-m`, `-um`, `-uW`, `-Xdev`. */
const PYTHON_VALUED = /^-[^-cmWX]*([mWX])([\s\S]*)$/;

/**
 * The words that may name the code an interpreter runs: its options and its script, not what the script is given. All of
 * them when the rules do not know which word is the script.
 */
function codeWords(spec: Interpreter, args: readonly ShellWord[]): readonly ShellWord[] {
  const python = spec === INTERPRETERS.get('python');
  for (let i = 0; i < args.length; i++) {
    const w = args[i]!.text;
    if (w === '--') return args.slice(0, i + 2);
    const [, letter, rest] = (python && PYTHON_VALUED.exec(w)) || [];
    if (letter === 'm') return (rest || args[i + 1]?.text) === 'json.tool' ? args.slice(0, i) : args;
    if (letter != null) {
      if (rest === '') i++;
      continue;
    }
    if (!/^[-+]./.test(w)) return args.slice(0, i + 1);
    if (spec.valued.includes(w)) i++;
    // An option not known to take the next word may take it.
    else if ((w.startsWith('--') && !w.includes('=')) || (!w.startsWith('--') && !python)) return args;
  }
  return args;
}

/** Adds what a line runs, the lines inside it included: to `runs` what a shell or a path runs, to `given` what any other program may. */
function addRun(read: ShellRead, runs: Set<string>, given: string[], depth = 0): void {
  if (!read.ok || depth > MAX_DEPTH) return;
  const inside = (code: string) => addRun(readShell(code), runs, given, depth + 1);
  read.substitutions.forEach(inside);
  for (const c of read.commands) {
    if (heredocShell(c) != null) for (const r of c.redirects) if (r.body != null) inside(r.body);
    const [first, ...args] = ranWords(c.words);
    if (first == null) continue;
    const name = fileName(first.text);
    if (first.text.includes('/')) runs.add(name);
    const spec = interpreterOf(name);
    if (spec === SHELL_INTERP) {
      for (const a of args) runs.add(fileName(a.text));
      const code = args[shellCodeAt(args) ?? -1];
      if (code != null) inside(code.text);
      continue;
    }
    if (READ_ONLY_COMMANDS.has(name) || RUNS_NO_FILE.includes(name) || GIVEN_NO_CODE.has(name)) continue;
    const words = spec != null && name !== 'deno' ? codeWords(spec, args) : [...args, ...c.redirects.flatMap((r) => (READ_REDIRECT.test(r.op) && r.target != null ? [r.target] : []))];
    for (const w of words) given.push(w.dollar || w.open || w.glob || w.brace || w.text === '-' || STDIN_PATH.test(w.text) ? '' : w.text);
  }
}

/** The place of a line inside the place of what runs it. */
function linePlace(outer: Place | null, read: ShellRead & { ok: true }): Place | null {
  if (outer == null || read.commands.some((c) => c.words.some((w) => MOVES_HOME.test(w.text)))) return null;
  const runs = new Set(outer.runs);
  const given = [...outer.given];
  addRun(read, runs, given);
  return { start: outer.start, dirs: outer.dirs == null ? null : lineDirs(read.commands, outer.dirs), fetches: outer.fetches || fetches(read), runs, given };
}

/** The here-document a command reads, last of all its input redirections, when its body is read. */
function readStdin(c: SimpleCommand): string | undefined {
  const last = c.redirects.filter((r) => /^0?</.test(r.op)).at(-1);
  return last != null && /^0?<<-?$/.test(last.op) ? last.body : undefined;
}

/** What a command puts on its standard output, when its words say it; undefined for any other. */
function printed(c: SimpleCommand): string | undefined {
  const [first, ...args] = c.words;
  if (first == null) return undefined;
  if (first.raw === 'cat' && args.every((a) => a.raw === '-')) return readStdin(c);
  if (first.raw === ':' || first.raw === 'true') return '';
  if ((first.raw !== 'echo' && first.raw !== 'printf') || args.some((a) => a.dollar || a.open || a.glob || a.brace)) return undefined;
  const words = args.map((a) => a.text);
  while (first.raw === 'echo' && /^-[neE]+$/.test(words[0] ?? '')) words.shift();
  return words.join(first.raw === 'echo' ? ' ' : '\n').replace(/\\n/g, '\n').replace(/\\t/g, '\t');
}

/** tee's files: null when it is not told by its words where they are. */
function teeReasons(args: readonly ShellWord[]): VerdictReason[] | null {
  const out: VerdictReason[] = [];
  let ended = false;
  for (const a of args) {
    if (!ended && a.raw === '--') ended = true;
    else if (!ended && /^-/.test(a.text)) {
      if (!/^(-[aip]+|--append|--ignore-interrupts)$/.test(a.raw)) return null;
    } else if (!discardedOrTmp(a)) {
      const r = fileReasons(a, place?.stdin, false, true);
      if (r == null) return null;
      out.push(...r);
    }
  }
  return out;
}

/**
 * cp of files and mv, over a file that is there too: null when an option is not one that only says how, a name is not
 * literal, or a place is outside. What mv takes away must be inside as well, and cp does not take a secret.
 */
function copyReasons(move: boolean, args: readonly ShellWord[]): VerdictReason[] | null {
  const files: ShellWord[] = [];
  let ended = false;
  for (const a of args) {
    if (!ended && a.raw === '--') ended = true;
    else if (!ended && /^-/.test(a.text)) {
      if (!(move ? /^(-[fvnui]+|--force|--verbose|--no-clobber|--update|--interactive)$/ : /^(-[fpvnui]+|--force|--preserve|--verbose|--no-clobber|--update|--interactive)$/).test(a.raw)) return null;
    } else files.push(a);
  }
  const to = files.pop();
  const dest = literalPath(to);
  if (to == null || dest == null || files.length === 0 || place == null) return null;
  const parts = (p: string) => p.split('/').filter((n) => n !== '' && n !== '.').join('/');
  // The start directory itself, or a name that can only be a directory's, is not the file written.
  const asFile = files.length === 1 && !/(^|\/)\.?$/.test(dest) && !(placesOf(dest) ?? []).every((p) => parts(p) === parts(place!.start));
  const out: VerdictReason[] = [];
  for (const f of files) {
    const from = literalPath(f);
    const name = from == null ? '' : fileName(from);
    if (from == null || ['', '.', '..', '~'].includes(name)) return null;
    const script = SCRIPT_NAME.test(name);
    if (move) {
      const at = judgedPlaces(from.replace(/(.)\/+$/, '$1'));
      if (at == null) return null;
      const why = at.map((p) => weightyFile(plainPath(p.path))).find((w) => w != null);
      if (why != null) out.push(base(f.raw, why));
      written.push(...at.map((p) => ({ ...p, entry: true, by: writer })));
    } else if (from.split('/').some((n) => SECRET_NAME.test(n))) return null;
    const under = `${dest.replace(/(.)\/+$/, '$1')}/${name}`;
    const r = [...(asFile ? [fileReasons(to, undefined, script)] : []), fileReasons({ ...to, text: under }, undefined, true)];
    if (r.some((x) => x == null)) return null;
    out.push(...r.flatMap((x) => x!));
  }
  return oncePerPart(out);
}

/** The files `sed -i` rewrites; null when it is not in place, or not told by its words what it does. */
function sedInPlaceReasons(args: readonly ShellWord[]): VerdictReason[] | null {
  if (args.some((a) => a.dollar || a.open || a.glob || a.brace)) return null;
  const rest: ShellWord[] = [];
  let inPlace = false;
  let script = false;
  for (let i = 0; i < args.length; i++) {
    const a = args[i]!;
    const m = /^-([nErsuz]*)i([A-Za-z0-9._~-]*)$/.exec(a.text);
    if (m != null || /^--in-place(=[A-Za-z0-9._~-]*)?$/.test(a.text)) {
      if (SCRIPT_NAME.test(a.text)) return null;
      inPlace = true;
      if (m != null && m[1] !== '') rest.push({ ...a, text: `-${m[1]}`, raw: `-${m[1]}` });
    } else if (a.text === '-e' || a.text === '--expression') {
      script = true;
      rest.push(a, ...args.slice(i + 1, i + 2));
      i++;
    } else if (/^-/.test(a.text) && !/^-[nErsuz]+$/.test(a.text)) return null;
    else rest.push(a);
  }
  if (!inPlace || sed.check(rest).length > 0) return null;
  const files = scan(rest, 'e', ['expression']).pos.slice(script ? 0 : 1);
  if (files.length === 0) return null;
  const out: VerdictReason[] = [];
  for (const f of files) {
    const r = fileReasons(f);
    if (r == null) return null;
    out.push(...r);
  }
  return out;
}

/** What a redirection of an internal box's command writes: nothing for a duplicate, an input, `/dev/null` or a file directly under `/tmp`. */
function redirectReasons(c: SimpleCommand): VerdictReason[] {
  const out: VerdictReason[] = [];
  for (const r of c.redirects) {
    const op = r.op.replace(/^[0-9]+/, '');
    const t = r.target;
    if (op === '<' || op === '<<<' || op === '<<' || op === '<<-') continue;
    if ((op === '>&' || op === '<&') && t != null && !t.dollar && /^([0-9]+|-)$/.test(t.text)) continue;
    if (discardedOrTmp(t)) continue;
    // One opened to read as well (`<>`) is asked wherever it is.
    out.push(...((op === '<>' ? null : fileReasons(t, /^1?[>&]/.test(r.op) ? printed(c) : undefined, false, true)) ?? [base(r.op, WRITE_REDIRECT_WHY())]));
  }
  return out;
}

/** Options and positionals of a command, as getopt would read them: the letters and long names set, each value, the rest. */
interface Scan<W extends Word> {
  short: Set<string>;
  long: string[];
  /** `-x` or `--name` (the full name when the written one is a prefix of a known value-taking one) → its value. */
  value: Map<string, W | null>;
  /** The same → every value it was given, for an option that may be written more than once. */
  values: Map<string, (W | null)[]>;
  /** The word that set an option — `-b`, `--become` — for the reason's part. */
  where: Map<string, string>;
  pos: W[];
}

function scan<W extends Word>(args: readonly W[], value = '', longValue: readonly string[] = []): Scan<W> {
  const s: Scan<W> = { short: new Set(), long: [], value: new Map(), values: new Map(), where: new Map(), pos: [] };
  const set = (key: string, v: W | null) => {
    s.value.set(key, v);
    s.values.set(key, [...(s.values.get(key) ?? []), v]);
  };
  let ended = false;
  for (let i = 0; i < args.length; i++) {
    const a = args[i]!;
    const w = a.text;
    if (ended || w === '-' || !w.startsWith('-')) {
      s.pos.push(a);
      continue;
    }
    if (w === '--') {
      ended = true;
      continue;
    }
    const long = longName(w);
    if (long != null) {
      s.long.push(long);
      s.where.set('--' + long, a.raw);
      const canon = longValue.find((n) => n.startsWith(long));
      const eq = w.indexOf('=');
      if (eq >= 0) set('--' + (canon ?? long), { ...a, text: w.substring(eq + 1) });
      else if (canon != null) set('--' + canon, args[++i] ?? null);
      continue;
    }
    const letters = shortLetters(w, value)!;
    for (const c of letters) {
      s.short.add(c);
      if (!s.where.has('-' + c)) s.where.set('-' + c, a.raw);
    }
    const last = letters[letters.length - 1]!;
    if (value.includes(last)) {
      const rest = w.substring(1 + letters.length);
      set('-' + last, rest !== '' ? { ...a, text: rest } : (args[++i] ?? null));
    }
  }
  return s;
}

/** Whether a long option written in `s` stands for one of `names` (a prefix counts, as getopt_long and argparse take it). */
const hasLong = (s: Scan<Word>, names: readonly string[]) => s.long.some((l) => namesOneOf(l, names));

/** The first word after the options a command takes before its subcommand; -1 when one of them is not known. */
function subcommandAt(args: readonly Word[], flags: readonly string[], valued: readonly string[]): number {
  let i = 0;
  while (i < args.length && args[i]!.text.startsWith('-')) {
    const w = args[i]!.text;
    if (flags.includes(w)) i++;
    else if (valued.includes(w)) i += 2;
    else if (valued.some((v) => v.startsWith('--') && w.startsWith(v + '='))) i++;
    else return -1;
  }
  return i;
}

type InternalCheck = (args: readonly ShellWord[], depth: number) => VerdictReason[];

const GIT_FLEET_READS = new Set([
  'status', 'log', 'diff', 'show', 'rev-parse', 'ls-files', 'describe', 'blame', 'annotate', 'shortlog', 'ls-remote', 'cat-file', 'show-ref',
  'for-each-ref', 'rev-list', 'merge-base', 'name-rev', 'whatchanged', 'ls-tree', 'count-objects', 'var', 'check-ignore', 'check-attr',
  'verify-commit', 'verify-tag', 'help', 'version', 'cherry', 'range-diff', 'show-branch', 'grep',
]);
const GIT_GLOBAL_FLAGS = [
  '--no-pager', '-P', '--paginate', '-p', '--no-optional-locks', '--bare', '--literal-pathspecs', '--glob-pathspecs', '--noglob-pathspecs',
  '--icase-pathspecs', '--no-replace-objects',
];

/**
 * git's subcommands that change only this box's repository and can be undone from the reflog, each with the options that
 * would make it lose work, rewrite beyond the reflog's reach or run a program — those ask (ADR w7gk2d). A subcommand
 * named neither here nor in {@link GIT_FLEET_READS} is asked, an alias included: an alias can run a shell command.
 */
/** What makes one form of a local subcommand ask: the option or word that does, or null when this form runs. */
type GitLocalCheck = (has: (...ws: string[]) => boolean, first: string | undefined) => string | null;
const none: GitLocalCheck = () => null;
const GIT_LOCAL: ReadonlyMap<string, GitLocalCheck> = new Map<string, GitLocalCheck>([
  ['add', none],
  ['commit', none],
  ['merge', none],
  ['cherry-pick', none],
  ['revert', none],
  ['am', none],
  // Outside a repository, or with --unsafe-paths, apply writes any file as patch does; --apply after a check applies.
  ['apply', (has) =>
    has('--unsafe-paths') ? '--unsafe-paths' : has('--index', '--cached') || (has('--check', '--stat') && !has('--apply')) ? null : 'apply'],
  ['mv', (has) => (has('-f', '--force') ? 'option' : null)],
  ['notes', (_h, first) => (first === 'prune' ? 'prune' : null)],
  ['init', (has) => (has('--template') ? '--template' : null)],
  ['fetch', (has) => (has('--upload-pack') ? '--upload-pack' : null)],
  ['pull', (has) => (has('--upload-pack') ? '--upload-pack' : null)],
  ['clone', (has) => (has('--upload-pack', '-u', '--config', '-c', '--template') ? 'option' : null)],
  ['switch', (has) => (has('-f', '--force', '--discard-changes', '-C', '--force-create') ? 'option' : null)],
  ['branch', (has) => (has('-D', '-f', '--force', '-M', '-C') ? 'option' : null)],
  ['tag', (has) => (has('-d', '--delete', '-f', '--force') ? 'option' : null)],
  ['stash', (_h, first) => (first === 'drop' || first === 'clear' ? first : null)],
  ['worktree', (_h, first) => (first === 'remove' || first === 'prune' ? first : null)],
  ['reflog', (_h, first) => (first === 'expire' || first === 'delete' ? first : null)],
  ['reset', (has) => (has('--hard', '--merge', '--keep') ? 'option' : null)],
  ['rebase', (has) => (has('-x', '--exec', '-i', '--interactive') ? 'option' : null)],
  ['restore', (has) => (has('--staged', '-S') && !has('--worktree', '-W') ? null : 'restore')],
  ['rm', (has) => (has('-f', '--force') ? 'option' : null)],
  ['clean', (has) => (has('-n', '--dry-run') && !has('-f', '--force') ? null : 'clean')],
  ['bisect', (_h, first) => (first === 'run' ? 'run' : null)],
]);

/**
 * A trusted git organisation: a git host (a DNS name, no port) and one owner on it, `github.com/acme`. The owner is
 * letters, digits, `.`, `_` and `-`, starting and ending with a letter or a digit, so it can never reach another path.
 */
const GIT_ORG = /^([A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?(?:\.[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?)+)\/([A-Za-z0-9](?:[A-Za-z0-9._-]{0,98}[A-Za-z0-9])?)$/;

const escapeRe = (text: string) => text.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');

/**
 * A repository of the trusted organisation, in any of the three forms git takes a remote of that host in — `https://`,
 * `ssh://git@` and `git@host:` — so code cloned, fetched or pulled from it runs unasked (ADR ww2vl4).
 */
function trustedRepo(org: string): RegExp {
  const m = GIT_ORG.exec(org)!;
  const host = escapeRe(m[1]!);
  const owner = escapeRe(m[2]!);
  return new RegExp(`^(https:\\/\\/${host}\\/|ssh:\\/\\/git@${host}\\/|git@${host}:)${owner}\\/[\\w.-]+\\/?$`, 'i');
}

// The trusted organisation of the judgement running now. Only `judgeCommand` sets it, for its own synchronous run, and puts
// back what was there: the readers below pass only their depth down a dozen recursive calls, and the rules stay pure.
let trustedOrgs: readonly string[] = [];
const CLONE_VALUE_LONG = [
  'origin', 'branch', 'upload-pack', 'reference', 'reference-if-able', 'depth', 'shallow-since', 'shallow-exclude', 'jobs',
  'separate-git-dir', 'config', 'template', 'filter', 'server-option', 'bundle-uri', 'ref-format',
];
const FETCH_VALUE_LONG = [
  'depth', 'deepen', 'shallow-since', 'shallow-exclude', 'jobs', 'upload-pack', 'server-option', 'negotiation-tip', 'refmap', 'strategy',
  'strategy-option', 'cleanup',
];

/**
 * clone's options that only shape what is taken from the repository it names. Any other may take objects from
 * elsewhere (`--bundle-uri`, `--reference`, `--recurse-submodules`) or run a program, and one git adds later is not
 * here either: it asks (ADR ww2vl4).
 */
const CLONE_SHORT_OK = 'bonjqv';
const CLONE_LONG_OK = [
  'depth', 'branch', 'single-branch', 'no-single-branch', 'origin', 'shallow-since', 'shallow-exclude', 'no-tags', 'filter', 'sparse',
  'no-checkout', 'jobs', 'quiet', 'verbose', 'progress',
];
const OUTSIDE_WHY = (sub: string) =>
  trustedOrgs.length === 0
    ? say('rule.gitFetchNoOrg', { sub })
    : say('rule.gitFetchOrg', { sub, trustedOrgs: trustedOrgs.join(", ") });

/**
 * What may bring code from outside the trusted git organisation into a box, where a script of it would then run
 * unasked (ADR ww2vl4). `clone` from any other place (a local path included), or with an option but those that only
 * shape what it takes; `fetch` and `pull` given a URL or a path — a remote's name is the box's own, and changing one asks.
 */
function outsideSource(sub: 'clone' | 'fetch' | 'pull', rest: readonly ShellWord[]): VerdictReason[] {
  const clone = sub === 'clone';
  const s = scan(rest, clone ? 'obujc' : 'josX', clone ? CLONE_VALUE_LONG : FETCH_VALUE_LONG);
  if (clone) {
    const short = [...s.short].find((c) => !CLONE_SHORT_OK.includes(c));
    const long = s.long.find((l) => !namesOneOf(l, CLONE_LONG_OK));
    const option = short != null ? s.where.get('-' + short) : long != null ? s.where.get('--' + long) : undefined;
    if (option != null) {
      return [base(option, say('rule.gitCloneOption', { option }))];
    }
  }
  const repo = s.pos[0];
  if (repo == null) return clone ? [base(sub, OUTSIDE_WHY(sub))] : [];
  const literal = !repo.dollar && !repo.open && !repo.glob && !repo.brace;
  if (!clone && literal && !/[/:\\]/.test(repo.text)) return [];
  return literal && trustedOrgs.some((org) => trustedRepo(org).test(repo.text)) ? [] : [base(repo.raw, OUTSIDE_WHY(sub))];
}

/**
 * On an internal box git runs unasked unless it can lose work, leave the box or run a program (ADR w7gk2d): a read, or a
 * local change the reflog undoes ({@link GIT_LOCAL}); `push`, `checkout`, `gc`, `prune`, `filter-branch`, `update-ref`,
 * a tool or a remote, and any subcommand this does not know, ask.
 */
const gitInternal: InternalCheck = (args) => {
  const at = subcommandAt(args, GIT_GLOBAL_FLAGS, ['-C', '--git-dir', '--work-tree', '--namespace']);
  if (at < 0) {
    const w = args.find((a) => a.text.startsWith('-'))!;
    return [base(w.text, say('rule.gitConfig', { text: w.text }))];
  }
  const sub = args[at];
  if (sub == null) return [];
  const rest = args.slice(at + 1);
  const t = (k: number) => rest[k]?.text;
  // An option counts as getopt reads it: `--upload-pack=x` and a prefix of a long name (`--ha`) are that option, and a
  // short one counts inside a cluster (`-fd` holds `-f`). A word that is another option's value is read too: asks more.
  const has = (...ws: string[]) =>
    rest.some((a) => {
      const long = longName(a.text);
      if (long != null) return namesOneOf(long, ws.filter((o) => o.startsWith('--')).map((o) => o.substring(2)));
      return (shortLetters(a.text) ?? []).some((c) => ws.includes('-' + c));
    });
  const s = sub.text;
  if (GIT_FLEET_READS.has(s)) {
    const out = forbiddenParts(rest, { long: ['output', 'open-files-in-pager'], short: s === 'grep' ? 'O' : '' }).map((p) =>
      base(p, say('rule.gitOptionRuns', { option: p })),
    );
    return out;
  }
  const local = GIT_LOCAL.get(s);
  if (local != null) {
    const outside = s === 'clone' || s === 'fetch' || s === 'pull' ? outsideSource(s, rest) : [];
    const hit = local(has, t(0));
    return hit == null ? outside : [...outside, base(s, say('rule.gitForm', { sub: s, form: hit }))];
  }
  let read = false;
  if (s === 'remote') read = rest.length === 0 || ['-v', '--verbose', 'show', 'get-url'].includes(t(0)!);
  else if (s === 'config') {
    read =
      (has('--get', '--get-all', '--get-regexp', '--get-urlmatch', '--list', '-l') || ['get', 'list'].includes(t(0) ?? '')) &&
      !has('--unset', '--unset-all', '--add', '--replace-all', '--rename-section', '--remove-section', '--edit', '-e');
  } else if (s === 'submodule') read = rest.length === 0 || ['status', 'summary'].includes(t(0)!);
  return read ? [] : [base(s, say('rule.gitSub', { sub: s }))];
};

const TERRAFORM_READS = new Set(['plan', 'show', 'output', 'validate', 'init', 'graph', 'console', 'version', 'fmt']);

/** terraform runs unasked unless it writes state or real resources — apply, destroy, import, refresh, state rm/mv/push, taint, force-unlock, workspace select… */
/**
 * The index of terraform's subcommand when it is written literally; infinity when it is not, or there is none. terraform
 * is judged by its subcommand (and a state, workspace or providers subcommand's next word, read as written), not by the
 * options after it: an argument the shell expands there could be only what could be written there, so it is not asked
 * (ADR np3v8d).
 */
function terraformSubAt(args: readonly ShellWord[]): number {
  const i = args.findIndex((a) => !a.text.startsWith('-'));
  const sub = args[i];
  return sub == null || sub.dollar || sub.open || sub.glob || sub.brace ? Infinity : i;
}

const terraformInternal: InternalCheck = (args) => {
  let i = 0;
  while (i < args.length && args[i]!.text.startsWith('-')) {
    const w = args[i]!.text;
    if (['-help', '--help', '-h', '-version', '--version', '-v'].includes(w)) return [];
    if (!w.startsWith('-chdir=')) return [base(w, say('rule.terraformOption', { option: w }))];
    i++;
  }
  const sub = args[i];
  if (sub == null) return [];
  const next = args.slice(i + 1).find((a) => !a.text.startsWith('-'))?.text;
  if (TERRAFORM_READS.has(sub.text)) return [];
  if (sub.text === 'state' && ['list', 'show', 'pull'].includes(next ?? '')) return [];
  if (sub.text === 'workspace' && ['list', 'show'].includes(next ?? '')) return [];
  if (sub.text === 'providers' && (next == null || next === 'schema')) return [];
  const name = `terraform ${sub.text}${next != null && ['state', 'workspace', 'providers'].includes(sub.text) ? ' ' + next : ''}`;
  return [base(sub.text, say('rule.terraformChanges', { name }))];
};

/** ansible's options that take a value, short and long — so a value is never read as an option. */
const ANSIBLE_VALUE = 'ieflutcTMmaBP';
const ANSIBLE_LONG_VALUE = [
  'inventory', 'extra-vars', 'forks', 'limit', 'tags', 'skip-tags', 'user', 'connection', 'timeout', 'module-path', 'module-name', 'args',
  'become-user', 'become-method', 'become-password-file', 'private-key', 'key-file', 'vault-id', 'vault-password-file', 'connection-password-file',
  'ssh-common-args', 'sftp-extra-args', 'scp-extra-args', 'ssh-extra-args', 'start-at-task', 'background', 'poll', 'tree', 'playbook-dir',
  'task-timeout',
];
const ANSIBLE_BECOME = ['become', 'become-user', 'become-method', 'become-password-file', 'ask-become-pass'];
const ANSIBLE_READ_MODULES = new Set(['setup', 'ping', 'stat', 'slurp', 'find', 'command', 'shell', 'raw', 'debug', 'package_facts', 'service_facts', 'getent']);
/** The command module's free-form parameters that may lead its command (`chdir=/srv ls`). */
const ANSIBLE_FREE_FORM = /^(chdir|creates|removes|warn|stdin|stdin_add_newline|strip_empty_ends)=\S+\s+/;

/** An ansible call's extra variables, wherever they are written: `-e` may be given more than once. */
const extraVars = (args: readonly ShellWord[]): ShellWord[] => [
  ...args.filter((a, i) => i > 0 && (args[i - 1]!.text === '-e' || namesOneOf(longName(args[i - 1]!.text) ?? '', ['extra-vars']))),
  ...args.filter((a) => /^(-e.|--extra-vars=)/.test(a.text)),
];

/** Running as root on the target: become (`-b`, `-K`, `--become…`), become set by an extra variable, or `-u root`. */
const becomeReasons = (s: Scan<ShellWord>, args: readonly ShellWord[]): VerdictReason[] => {
  const short = ['b', 'K'].find((c) => s.short.has(c));
  const long = s.long.find((l) => namesOneOf(l, ANSIBLE_BECOME));
  const why = say('rule.ansibleBecome');
  if (short != null || long != null) return [base(short != null ? s.where.get('-' + short)! : s.where.get('--' + long)!, why)];
  const extra = extraVars(args).find((a) => /become|ansible_user\W*root/.test(a.text));
  if (extra != null) return [base(extra.raw, why)];
  const user = s.value.get('-u') ?? s.value.get('--user') ?? null;
  if (user != null && (user.dollar || user.text === 'root')) return [base(user.raw, say('rule.ansibleRoot'))];
  return [];
};

const JINJA_WHY = (): string => say('rule.ansibleJinja');

/**
 * The text as ansible renders it when each Jinja expression in it is only a string literal (`{{ "{{" }}` is `{{`); null
 * when any other expression, a statement or a comment is in it — a lookup runs a command where ansible runs, `--check`
 * or not (ADR fmm88k).
 */
function literalJinja(text: string): string | null {
  let out = '';
  let i = 0;
  while (i < text.length) {
    const open = text.slice(i, i + 2);
    if (open === '{%' || open === '{#') return null;
    if (open !== '{{') {
      out += text[i++];
      continue;
    }
    let j = i + 2;
    while (/\s/.test(text[j] ?? '')) j++;
    const q = text[j];
    if (q !== '"' && q !== "'") return null;
    const end = text.indexOf(q, j + 1);
    if (end < 0) return null;
    const literal = text.slice(j + 1, end);
    if (literal.includes('\\')) return null;
    j = end + 1;
    while (/\s/.test(text[j] ?? '')) j++;
    if (text.slice(j, j + 2) !== '}}') return null;
    out += literal;
    i = j + 2;
  }
  return out;
}

const extraVarsJinja = (args: readonly ShellWord[]): VerdictReason[] =>
  extraVars(args).filter((v) => literalJinja(v.text) == null).map((v) => base(v.raw, JINJA_WHY()));

/**
 * The words ansible's command module runs, split as Python's shlex splits them and quoted for the reader: the module
 * runs them with no shell, so no wildcard, brace or operator in them means anything. Null when a `$` or a backquote is
 * in them (the module expands variables) or a quote is left open — the shell's reading then judges them.
 */
function commandModuleLine(text: string): string | null {
  if (/[$`]/.test(text)) return null;
  const words: string[] = [];
  let cur = '';
  let inWord = false;
  let quote: string | null = null;
  for (let i = 0; i < text.length; i++) {
    const ch = text[i]!;
    if (quote === "'") {
      if (ch === "'") quote = null;
      else cur += ch;
    } else if (quote === '"') {
      if (ch === '"') quote = null;
      else if (ch === '\\' && (text[i + 1] === '"' || text[i + 1] === '\\')) cur += text[++i];
      else cur += ch;
    } else if (/\s/.test(ch)) {
      if (inWord) words.push(cur);
      cur = '';
      inWord = false;
    } else {
      inWord = true;
      if (ch === "'" || ch === '"') quote = ch;
      else if (ch === '\\') {
        if (i + 1 >= text.length) return null;
        cur += text[++i];
      } else cur += ch;
    }
  }
  if (quote != null) return null;
  if (inWord) words.push(cur);
  return words.map((w) => `'${w.replace(/'/g, "'\\''")}'`).join(' ');
}

const playbookInternal: InternalCheck = (args) => {
  const s = scan(args, ANSIBLE_VALUE, ANSIBLE_LONG_VALUE);
  const jinja = extraVarsJinja(args);
  if (s.short.has('C') || hasLong(s, ['check', 'syntax-check', 'list-hosts', 'list-tasks', 'list-tags'])) return jinja;
  return [...jinja, base('ansible-playbook', say('rule.ansibleCheck'))];
};

/**
 * An ad-hoc ansible call runs unasked with no become, no Jinja but string literals, a module that only reads and — for
 * command, shell, raw — a command these rules let run. Become is named beside the rest, so an ask under `-b` still
 * shows what would run as root.
 */
const ansibleInternal: InternalCheck = (args, depth) => {
  const s = scan(args, ANSIBLE_VALUE, ANSIBLE_LONG_VALUE);
  return [...becomeReasons(s, args), ...extraVarsJinja(args), ...ansibleRunReasons(s, depth)];
};

const ansibleRunReasons = (s: Scan<ShellWord>, depth: number): VerdictReason[] => {
  const a = s.value.get('-a') ?? s.value.get('--args') ?? null;
  const code = a == null ? '' : literalJinja(a.text);
  if (a != null && code == null) return [base(a.raw, JINJA_WHY())];
  const m = s.value.get('-m') ?? s.value.get('--module-name') ?? null;
  if (m?.dollar) return [base(m.raw, EXPANDS_WHY())];
  const mod = (m?.text ?? 'command').replace(/^ansible\.(builtin|legacy)\./, '');
  // debug's var is a Jinja expression without the braces: only a plain name is read.
  if (mod === 'debug' && /\bvar\b/.test(code!) && !/^\s*var=[A-Za-z_][\w.]*\s*$/.test(code!)) {
    return [base(a!.raw, say('rule.ansibleVar'))];
  }
  if (s.short.has('C') || hasLong(s, ['check'])) return [];
  if (s.short.has('t') || hasLong(s, ['tree'])) return [base(s.where.get('-t') ?? s.where.get('--tree') ?? '-t', say('rule.ansibleTree'))];
  if (!ANSIBLE_READ_MODULES.has(mod)) return [base(m?.raw ?? mod, say('rule.ansibleModule', { module: mod }))];
  if (!['command', 'shell', 'raw'].includes(mod) || a == null) return [];
  if (a.dollar) return [base(a.raw, say('rule.ansibleVariable'))];
  let inner = code!.trim();
  while (ANSIBLE_FREE_FORM.test(inner)) inner = inner.replace(ANSIBLE_FREE_FORM, '');
  if (/^executable=/.test(inner)) return [base('executable=', say('rule.ansibleShell'))];
  // Only a module named on the line: a configured default may be the shell module.
  const line = m != null && mod === 'command' ? commandModuleLine(inner) : null;
  // It runs on the machines the inventory names, in a directory of theirs.
  return placed(null, () => internalReasonsAt(line ?? inner, depth + 1)).map((r) => ({ ...r, why: say('rule.ansibleInner', { why: r.why }) }));
};

const DOCKER_FLAGS = ['-D', '--debug', '--tls', '--tlsverify', '--remote', '-r'];
const DOCKER_VALUED = ['-H', '--host', '-c', '--context', '--config', '-l', '--log-level', '--url', '--connection', '--root', '--runroot', '--identity'];
const DOCKER_FLEET_READS = new Set(['ps', 'images', 'logs', 'inspect', 'stats', 'version', 'info', 'top', 'port', 'diff', 'events', 'history', 'search']);
const DOCKER_OBJECT_READS: ReadonlyMap<string, readonly string[]> = new Map(Object.entries<readonly string[]>({
  image: ['ls', 'list', 'inspect', 'history'],
  container: ['ls', 'list', 'ps', 'inspect', 'logs', 'top', 'port', 'diff', 'stats'],
  network: ['ls', 'list', 'inspect'],
  volume: ['ls', 'list', 'inspect'],
  system: ['df', 'info', 'events'],
  context: ['ls', 'list', 'show', 'inspect'],
  buildx: ['ls', 'version', 'inspect', 'du'],
  manifest: ['inspect'],
  pod: ['ps', 'ls', 'list', 'inspect', 'logs', 'top', 'stats'],
}));
const COMPOSE_FLAGS = ['--compatibility', '--all-resources'];
const COMPOSE_VALUED = ['-f', '--file', '-p', '--project-name', '--project-directory', '--env-file', '--profile', '--ansi', '--progress', '--parallel'];
const COMPOSE_READS = ['ps', 'logs', 'config', 'ls', 'images', 'top', 'version', 'port', 'events'];

const composeReasons = (name: string, args: readonly ShellWord[]): VerdictReason[] => {
  const at = subcommandAt(args, COMPOSE_FLAGS, COMPOSE_VALUED);
  if (at < 0) {
    const w = args.find((a) => a.text.startsWith('-'))!;
    return [base(w.text, say('rule.optionUnread', { name, text: w.text }))];
  }
  const sub = args[at];
  if (sub == null || COMPOSE_READS.includes(sub.text)) return [];
  return [base(sub.text, say('rule.composeMakes', { name, text: sub.text }))];
};

/** docker and podman run unasked for a read subcommand (and `<object> ls/inspect`); exec, run, rm, cp, compose up… are asked. */
const dockerInternal = (name: string): InternalCheck => (args) => {
  const at = subcommandAt(args, DOCKER_FLAGS, DOCKER_VALUED);
  if (at < 0) {
    const w = args.find((a) => a.text.startsWith('-'))!;
    return [base(w.text, say('rule.optionUnreadBeforeSub', { name, text: w.text }))];
  }
  const sub = args[at];
  if (sub == null) return [];
  const rest = args.slice(at + 1);
  if (DOCKER_FLEET_READS.has(sub.text)) return [];
  if (sub.text === 'compose') return composeReasons(`${name} compose`, rest);
  const reads = DOCKER_OBJECT_READS.get(sub.text);
  if (reads != null && rest[0] != null && reads.includes(rest[0].text)) return [];
  if (sub.text === 'exec') return [base('exec', say('rule.containerExec', { name }))];
  return [base(sub.text, say('rule.containerChanges', { name, text: sub.text }))];
};

const SYSTEMCTL_FLEET_READS = new Set([
  ...SYSTEMCTL_READS, 'list-unit-files', 'list-sockets', 'list-dependencies', 'list-jobs', 'list-paths', 'list-automounts', 'list-machines',
  'get-default', 'show-environment', 'is-system-running', 'help',
]);

const systemctlInternal: InternalCheck = (args) => {
  let i = 0;
  while (i < args.length && (SYSTEMCTL_LEADING as readonly string[]).includes(args[i]!.text)) i++;
  const sub = args[i];
  if (sub == null) return [];
  if (sub.text.startsWith('-')) return [base(sub.text, say('rule.systemctlOption', { text: sub.text }))];
  return SYSTEMCTL_FLEET_READS.has(sub.text) ? systemctlHost(args.slice(i + 1)) : [base(sub.text, say('rule.systemctlChanges', { text: sub.text }))];
};

const serviceInternal: InternalCheck = (args) =>
  args.some((a) => a.text === '--status-all') || args[args.length - 1]?.text === 'status' ? [] : [base('service', say('rule.service'))];

const GH_READS: ReadonlyMap<string, readonly string[]> = new Map(Object.entries<readonly string[]>({
  pr: ['view', 'list', 'diff', 'checks', 'status'],
  issue: ['view', 'list', 'status'],
  run: ['view', 'list', 'watch'],
  repo: ['view', 'list'],
  release: ['view', 'list'],
  workflow: ['view', 'list'],
  label: ['list'],
  auth: ['status'],
  gist: ['view', 'list'],
  cache: ['list'],
  secret: ['list'],
  variable: ['list'],
  ruleset: ['view', 'list', 'check'],
  org: ['list'],
  project: ['view', 'list', 'item-list', 'field-list'],
}));

/** gh runs unasked for what only reads GitHub: a view or a list, a search, `gh api` with GET. */
const ghInternal: InternalCheck = (args) => {
  const g = args[0];
  if (g == null) return [];
  if (g.text.startsWith('-')) return ['--version', '--help', '-h'].includes(g.text) ? [] : [base(g.text, say('rule.ghOption', { text: g.text }))];
  if (g.text === 'status' || g.text === 'search') return [];
  if (g.text === 'api') {
    const s = scan(args.slice(1), 'XfFHpqt', ['method', 'field', 'raw-field', 'input', 'header', 'jq', 'template', 'hostname', 'preview', 'cache']);
    const m = s.value.get('-X') ?? s.value.get('--method') ?? null;
    const get = m == null || (!m.dollar && m.text.toUpperCase() === 'GET');
    if (m != null && !get) return [base(m.raw, say('rule.ghApiMethod', { text: m.text }))];
    if (m == null && (s.short.has('f') || s.short.has('F') || hasLong(s, ['field', 'raw-field', 'input']))) {
      return [base(s.where.get('-f') ?? s.where.get('-F') ?? 'api', say('rule.ghApiFields'))];
    }
    return [];
  }
  const v = args[1];
  if (v != null && (GH_READS.get(g.text) ?? []).includes(v.text)) return [];
  const name = `gh ${g.text}${v != null ? ' ' + v.text : ''}`;
  return [base(v?.text ?? g.text, say('rule.ghWrites', { name }))];
};

const CURL_VALUE = 'AbcCdDeEFHKmoPQrtTuUwxXyYz';
const CURL_LONG_VALUE = [
  'data', 'data-raw', 'data-binary', 'data-urlencode', 'data-ascii', 'form', 'form-string', 'upload-file', 'output', 'output-dir', 'config',
  'cookie', 'cookie-jar', 'dump-header', 'header', 'user', 'user-agent', 'request', 'url', 'proxy', 'max-time', 'connect-timeout', 'cacert',
  'cert', 'key', 'resolve', 'json', 'referer', 'write-out', 'retry', 'trace', 'trace-ascii', 'libcurl', 'etag-save', 'hsts', 'alt-svc',
];
const CURL_SENDS = 'dFTOoKcD';
const CURL_SENDS_LONG = [
  'data', 'data-raw', 'data-binary', 'data-urlencode', 'data-ascii', 'form', 'form-string', 'upload-file', 'output', 'output-dir',
  'remote-name', 'remote-name-all', 'config', 'cookie-jar', 'dump-header', 'json', 'trace', 'trace-ascii', 'libcurl', 'etag-save', 'hsts',
  'alt-svc',
];

/** curl's options that write a file they are given. */
const CURL_WRITES = 'ocD';
const CURL_WRITES_LONG = ['output', 'cookie-jar', 'dump-header', 'trace', 'trace-ascii', 'libcurl', 'etag-save', 'hsts', 'alt-svc'];

/**
 * curl runs unasked when it only fetches: no data or file sent, no method but GET or HEAD, nothing written to a file but
 * standard output, `/dev/null`, a file directly under `/tmp` (ADR tw8cxi) or one in the start directory — as a redirection there.
 */
const curlInternal: InternalCheck = (args) => {
  const s = scan(args, CURL_VALUE, CURL_LONG_VALUE);
  const out: VerdictReason[] = [];
  // Every value counts: an option written twice writes twice.
  const keepsNothing = (key: string) => (s.values.get(key) ?? [null]).every((v) =>
    v != null && ((v.text === '-' && !v.dollar) || discardedOrTmp(v) || ((key === '-o' || key === '--output') && fileReasons(v, undefined, false, true)?.length === 0)));
  // With -G the data goes into the URL of a GET, as a query: nothing is sent but what the URL says — unless a value
  // reads a file (`@file`, `name@file`) or the shell decides how it begins.
  const get = s.short.has('G') || hasLong(s, ['get']);
  const inQuery = (key: string, file: RegExp) =>
    get && (s.values.get(key) ?? [null]).every((v) => v != null && !v.open && !file.test(v.text));
  for (const c of CURL_SENDS) {
    if (!s.short.has(c) || (CURL_WRITES.includes(c) && keepsNothing('-' + c))) continue;
    if (c === 'd' && inQuery('-d', /^[@$`]/)) continue;
    out.push(base(s.where.get('-' + c)!, say('rule.curlShort', { option: c })));
  }
  for (const l of s.long) {
    if (!namesOneOf(l, CURL_SENDS_LONG)) continue;
    const canon = CURL_LONG_VALUE.find((n) => n.startsWith(l)) ?? l;
    if (CURL_WRITES_LONG.includes(canon) && keepsNothing('--' + canon)) continue;
    if (['data', 'data-ascii', 'data-binary'].includes(canon) && inQuery('--' + canon, /^[@$`]/)) continue;
    if (canon === 'data-raw' && inQuery('--data-raw', /^[$`]/)) continue;
    // `name=content` or `name@file`: whichever of `=` and `@` comes first decides.
    if (canon === 'data-urlencode' && inQuery('--data-urlencode', /^[^=@$`]*[@$`]/)) continue;
    out.push(base(s.where.get('--' + l)!, say('rule.curlLong', { option: l })));
  }
  const m = s.value.get('-X') ?? s.value.get('--request') ?? null;
  if (m != null && (m.dollar || !['GET', 'HEAD', 'OPTIONS'].includes(m.text.toUpperCase()))) out.push(base(m.raw, say('rule.curlMethod', { text: m.text })));
  return out;
};

/** An interpreter's options: those that give it code to run, and those that take the next word as a value. */
interface Interpreter {
  /** Short letters that give the code inline (`-c`, `-e`). */
  inline: string;
  long: readonly string[];
  /** Options that take the next word as their value. */
  valued: readonly string[];
}
const SHELL_INTERP: Interpreter = { inline: 'cs', long: [], valued: ['--rcfile', '--init-file'] };
/** The shells whose language is the one {@link readShell} reads: their `-c` code, when literal, is judged like any command. */
const POSIX_SHELLS = new Set(['sh', 'bash', 'dash', 'ash']);
const INTERPRETERS: ReadonlyMap<string, Interpreter> = new Map(Object.entries<Interpreter>({
  sh: SHELL_INTERP, bash: SHELL_INTERP, dash: SHELL_INTERP, zsh: SHELL_INTERP, ksh: SHELL_INTERP, ash: SHELL_INTERP, fish: { inline: 'c', long: ['command'], valued: [] },
  python: { inline: 'c', long: [], valued: ['-m', '-W', '-X'] },
  perl: { inline: 'eE', long: [], valued: [] },
  ruby: { inline: 'e', long: [], valued: ['-r', '-I'] },
  node: { inline: 'ep', long: ['eval', 'print'], valued: ['-r', '--require', '--import'] },
  nodejs: { inline: 'ep', long: ['eval', 'print'], valued: ['-r', '--require', '--import'] },
  deno: { inline: '', long: ['eval'], valued: [] },
  php: { inline: 'rRBE', long: ['run'], valued: ['-c', '-d', '-z'] },
  lua: { inline: 'e', long: [], valued: ['-l'] },
}));
const interpreterOf = (name: string): Interpreter | undefined => INTERPRETERS.get(/^python[0-9.]*$/.test(name) ? 'python' : name);

/** bash's long options it also takes with one dash (`-login`): an `o` in them is no letter that takes a value. */
const BASH_LONG_ONE_DASH = /^-(login|noprofile|noediting|init-file)$/;

/**
 * How many of the next words a POSIX shell's option word takes as values: one for each `o` or `O`, wherever it stands in the
 * cluster — `-euo pipefail`, `-oe pipefail`.
 */
const shellValues = (w: string): number => {
  if (w.startsWith('--')) return SHELL_INTERP.valued.includes(w) ? 1 : 0;
  if (BASH_LONG_ONE_DASH.test(w)) return w === '-init-file' ? 1 : 0;
  return [...w].filter((c) => c === 'o' || c === 'O').length;
};

/** A cluster of zsh or ksh that takes a value: letters after its `o` are the value (`-oerrexit`), and `-O` takes none. */
const OTHER_SHELL_VALUED = /^[-+][^-oO]*o$/;

/** The index of a POSIX shell's `-c` code, given the index of the option that names it; null when the code is not read. */
const shellCodeIndex = (args: readonly ShellWord[], at: number): number | null => {
  const option = args[at]!.text;
  if (!option.startsWith('-') || option.startsWith('--') || /[sOo]/.test(option)) return null;
  let j = at + 1;
  while (j < args.length && /^[-+]./.test(args[j]!.text)) {
    const w = args[j]!.text;
    if (w === '--') {
      j++;
      break;
    }
    if (/^[-+][^-]*[cs]/.test(w)) return null;
    j += 1 + shellValues(w);
  }
  return j;
};

/** The index of the `-c` code a POSIX shell's words give it, as {@link interpreterInternal} finds it; null when none. */
const shellCodeAt = (args: readonly ShellWord[]): number | null => {
  for (let i = 0; i < args.length; i++) {
    const w = args[i]!.text;
    if (w === '--' || w === '-' || !/^[-+]/.test(w)) return null;
    if (!w.startsWith('--') && [...w.substring(1)].some((c) => SHELL_INTERP.inline.includes(c))) return shellCodeIndex(args, i);
    i += shellValues(w);
  }
  return null;
};

/**
 * The code of `sh -c` / `bash -c` (ADR c5lq8t): the first word after the options. A literal one — no expansion, no
 * wildcard, no brace — is judged like any command, one level deeper. Any other is asked as code the rules do not read,
 * and what can be read of it is named before that, so the ask shows what would run (ADR gq7m2w).
 */
const shellCodeReasons = (name: string, args: readonly ShellWord[], at: number, depth: number): VerdictReason[] => {
  const unread = [inlineReason(name, args[at]!.text)];
  const j = shellCodeIndex(args, at);
  const code = j == null ? undefined : args[j];
  if (code == null || code.text === '-') return unread;
  const inner = internalReasonsAt(code.text, depth + 1).map((r) => ({ ...r, why: say('rule.shellC', { name, why: r.why }) }));
  if (code.dollar || code.open || code.glob || code.brace) return oncePerPart([...inner, ...unread]);
  return inner;
};

/**
 * An interpreter runs unasked when it is given a script file: code given inline (`bash -c`, `python3 -c`, `perl -e`), or
 * read from its standard input (`| sh`, `python3 -`), is asked — the rules do not read it. `python3 -m pip` is pip's. A
 * POSIX shell's literal `-c` code is the exception: it is read ({@link shellCodeReasons}).
 */
const interpreterInternal = (name: string, spec: Interpreter): InternalCheck => (args, depth) => {
  for (let i = 0; i < args.length; i++) {
    const w = args[i]!.text;
    if (w === '--') return args[i + 1] == null || STDIN_PATH.test(args[i + 1]!.text) ? [stdinReason(name)] : [];
    if (w === '-' || STDIN_PATH.test(w)) return [stdinReason(name)];
    if (/^--?(version|help)$/.test(w) || (w === '-V' && spec === INTERPRETERS.get('python'))) return [];
    if (w.startsWith('--')) {
      if (namesOneOf(longName(w) ?? '', spec.long)) return [inlineReason(name, w)];
      if (spec.valued.includes(w)) i++;
      continue;
    }
    if (w.startsWith('-') || w.startsWith('+')) {
      if ([...w.substring(1)].some((c) => spec.inline.includes(c))) {
        return POSIX_SHELLS.has(name) ? shellCodeReasons(name, args, i, depth) : [inlineReason(name, w)];
      }
      const [, letter, rest] = (spec === INTERPRETERS.get('python') && PYTHON_VALUED.exec(w)) || [];
      if (letter === 'm') {
        const module = rest || args[i + 1]?.text;
        return ['pip', 'pip3', 'ensurepip'].includes(module ?? '') ? packageInternal('pip', PIP_READS)(args.slice(i + (rest ? 1 : 2)), depth) : [];
      }
      if (spec === SHELL_INTERP) i += POSIX_SHELLS.has(name) ? shellValues(w) : OTHER_SHELL_VALUED.test(w) ? 1 : 0;
      else if (letter != null ? rest === '' : spec.valued.includes(w)) i++;
      continue;
    }
    return [];
  }
  return [stdinReason(name)];
};
const inlineReason = (name: string, part: string) => base(part, say('rule.inlineCode', { name }));
const stdinReason = (name: string) => base(name, say('rule.stdinCode', { name }));

/** A package manager runs unasked for a subcommand that only reads (`pip list`, `npm ls`, `apt show`) or its version. */
const packageInternal = (name: string, reads: readonly string[]): InternalCheck => (args) => {
  const first = args.find((a) => !a.text.startsWith('-'));
  if (first == null) return args.some((a) => /^(-v|-V|--version|--help|-h)$/.test(a.text)) ? [] : [base(name, say('rule.packages', { name }))];
  if (reads.includes(first.text)) {
    const second = args[args.indexOf(first) + 1]?.text;
    if (first.text === 'config' && !['get', 'list'].includes(second ?? '')) return [base(first.text, say('rule.packageConfig', { name }))];
    if (first.text === 'audit' && second === 'fix') return [base('fix', say('rule.packageAudit', { name }))];
    return [];
  }
  return [base(first.text, say('rule.packagesSub', { name, text: first.text }))];
};
const PIP_READS = ['list', 'show', 'freeze', 'check', 'help', 'inspect', 'index', 'debug', 'search', 'config'];
const NPM_READS = ['ls', 'list', 'll', 'la', 'view', 'info', 'show', 'outdated', 'help', 'root', 'prefix', 'whoami', 'ping', 'search', 'explain', 'why', 'config', 'audit'];
const YARN_READS = ['list', 'info', 'why', 'outdated', 'config', 'help'];
const PNPM_READS = ['ls', 'list', 'why', 'outdated', 'view', 'info', 'config', 'help', 'audit'];
const APT_READS = ['list', 'show', 'search', 'policy', 'depends', 'rdepends', 'showsrc', 'help'];
const SNAP_READS = ['list', 'info', 'find', 'version', 'connections', 'services', 'changes', 'tasks', 'warnings', 'help'];

/** The letters of every short-option cluster, plus an old-style first word (`tar xzf`). */
const clusterLetters = (args: readonly Word[], oldStyle = false): string =>
  (oldStyle && args[0] != null && !args[0].text.startsWith('-') ? args[0].text : '') +
  args.filter((a) => a.text.startsWith('-') && !a.text.startsWith('--')).map((a) => a.text.substring(1)).join('');
const longsOf = (args: readonly Word[]) => args.map((a) => longName(a.text)).filter((l): l is string => l != null);

const TAR_RUNS = ['to-command', 'use-compress-program', 'checkpoint-action', 'info-script', 'new-volume-script', 'rmt-command', 'rsh-command'];
const tarInternal: InternalCheck = (args) => {
  const letters = clusterLetters(args, true);
  const longs = longsOf(args);
  const listing = (letters.includes('t') || longs.some((l) => namesOneOf(l, ['list']))) && !/[xcruAIF]/.test(letters);
  if (listing && !longs.some((l) => namesOneOf(l, [...TAR_RUNS, 'extract', 'create', 'append', 'update', 'delete', 'remove-files']))) return [];
  return [base('tar', say('rule.tar'))];
};

const unzipInternal: InternalCheck = (args) =>
  /[ltZpvz]/.test(clusterLetters(args)) ? [] : [base('unzip', say('rule.unzip'))];

/** gzip and its kin replace the file they are given — unasked only to stdout, to list, to test, or on standard input. */
const compressorInternal = (name: string): InternalCheck => (args) => {
  const letters = clusterLetters(args);
  const longs = longsOf(args);
  const files = args.filter((a) => !a.text.startsWith('-') || a.text === '-');
  if (files.length === 0 || /[clt]/.test(letters) || longs.some((l) => namesOneOf(l, ['stdout', 'to-stdout', 'list', 'test']))) return [];
  return [base(name, say('rule.compress', { name }))];
};

const dpkgInternal: InternalCheck = (args) => {
  const letters = clusterLetters(args);
  const longs = longsOf(args);
  const read =
    /[lLsSp]/.test(letters) ||
    longs.some((l) => ['list', 'listfiles', 'status', 'search', 'print-avail', 'get-selections', 'compare-versions', 'version', 'print-architecture', 'audit'].includes(l));
  const write = /[irPxXA]/.test(letters) || longs.some((l) => ['install', 'remove', 'purge', 'unpack', 'configure', 'set-selections', 'clear-selections'].includes(l));
  return read && !write ? [] : [base('dpkg', say('rule.dpkg'))];
};

const mountInternal: InternalCheck = (args) =>
  args.every((a) => a.text.startsWith('-') || args[args.indexOf(a) - 1]?.text === '-t') && !/[aB]/.test(clusterLetters(args))
    ? []
    : [base('mount', say('rule.mount'))];

const iptablesInternal = (name: string): InternalCheck => (args) => {
  const s = scan(args, 'tjgiopsdmwW', ['table', 'jump', 'goto', 'in-interface', 'out-interface', 'protocol', 'source', 'destination', 'match', 'wait']);
  const write = [...'ADIRFXNPZE'].some((c) => s.short.has(c)) || hasLong(s, ['append', 'delete', 'insert', 'replace', 'flush', 'delete-chain', 'new-chain', 'policy', 'zero', 'rename-chain']);
  const read = s.short.has('L') || s.short.has('S') || hasLong(s, ['list', 'list-rules']);
  return read && !write ? [] : [base(name, say('rule.firewall', { name }))];
};

/** The first positional, for the commands whose first one says what they do. */
const firstPositional = (args: readonly Word[]) => args.find((a) => !a.text.startsWith('-'));
const readsBy = (name: string, reads: readonly string[], why: (what: string) => string, none = true): InternalCheck => (args) => {
  const first = firstPositional(args);
  return (first == null && none) || (first != null && reads.includes(first.text)) ? [] : [base(first?.text ?? name, why(`${name}${first != null ? ' ' + first.text : ''}`))];
};

const IP_WRITES = ['add', 'del', 'delete', 'set', 'flush', 'change', 'replace', 'append', 'prepend', 'save', 'restore', 'exec', 'attach', 'detach'];
const ipInternal: InternalCheck = (args) => {
  const w = args.find((a) => IP_WRITES.includes(a.text) || ['-b', '-batch', '--batch'].includes(a.text));
  return w == null ? [] : [base(w.text, say('rule.ip', { text: w.text }))];
};

const sysctlInternal: InternalCheck = (args) => {
  const w = args.find((a) => (!a.text.startsWith('-') && a.text.includes('=')) || /^-[a-zA-Z]*[wp]/.test(a.text) || /^--(write|load|system)/.test(a.text));
  return w == null ? [] : [base(w.text, say('rule.sysctl'))];
};

const CTL_READS = [
  'status', 'show', 'list-timezones', 'list-locales', 'list-keymaps', 'list-x11-keymap-models', 'list-x11-keymap-layouts', 'list-x11-keymap-variants',
  'list-x11-keymap-options', 'timesync-status', 'show-timesync', 'list-sessions', 'list-users', 'list-seats', 'show-session', 'show-user',
  'show-seat', 'session-status', 'user-status', 'seat-status',
];
const ctlInternal = (name: string): InternalCheck => (args) => {
  const pos = args.filter((a) => !a.text.startsWith('-'));
  if (pos.length === 0 || CTL_READS.includes(pos[0]!.text) || (pos[0]!.text === 'hostname' && pos.length === 1)) return [];
  return [base(pos[0]!.text, say('rule.systemSetting', { name, text: pos[0]!.text }))];
};

const crontabInternal: InternalCheck = (args) => {
  const s = scan(args, 'u');
  return s.short.has('l') && !s.short.has('e') && !s.short.has('r') && !s.short.has('i') && s.pos.length === 0 ? [] : [base('crontab', say('rule.crontab'))];
};

const GCLOUD_READS = ['list', 'describe', 'get-iam-policy', 'get-serial-port-output', 'read', 'info', 'version', 'get-value', 'get-guest-attributes', 'list-grantable-roles', 'tail'];
const GCLOUD_WRITES = /^(set|add|remove|create|delete|update|patch|deploy|import|export|apply|ssh|scp|reset|stop|start|resize|move|attach|detach|enable|disable|print-access-token|print-identity-token|login|activate-service-account|revoke|configure-docker|copy-files|rsync|cp|mv|rm|undelete|restore|rollback|cancel|abandon|recreate|suspend|resume|use|unset|get-credentials|tunnel|init)/;
/** gcloud runs unasked when its command is a read (list, describe…) and no word of it names a change. */
const gcloudInternal: InternalCheck = (args) => {
  const pos = args.filter((a) => !a.text.startsWith('-'));
  const write = pos.find((a) => GCLOUD_WRITES.test(a.text));
  if (write != null && /^print-(access|identity)-token$/.test(write.text)) {
    return [base(write.text, say('rule.gcloudToken', { text: write.text }))];
  }
  if (write != null) return [base(write.text, say('rule.gcloudChanges', { text: write.text }))];
  if (pos.some((a) => GCLOUD_READS.includes(a.text))) return [];
  if (args.some((a) => /^--(version|help)$/.test(a.text))) return [];
  return [base(pos[pos.length - 1]?.text ?? 'gcloud', say('rule.gcloudUnknown'))];
};

const opensslInternal: InternalCheck = (args) => {
  const w = args.find((a) => ['-out', '-keyout', '-writerand'].includes(a.text));
  return w == null ? [] : [base(w.text, say('rule.opensslWrites', { text: w.text }))];
};

/** Commands that run another command: the index of the one they run, null when none, or a reason it cannot be read. */
type Wrapper = (args: readonly ShellWord[]) => number | null | VerdictReason;
/**
 * Where the options end. An option of `valued` takes the next word as its value at the end of a cluster (`-vk 5`) and as a
 * shortened long name (`--sig KILL`) too.
 */
const skipOptions = (args: readonly ShellWord[], valued: readonly string[]): number => {
  let i = 0;
  while (i < args.length && args[i]!.text.startsWith('-') && args[i]!.text !== '-') {
    const w = args[i]!.text;
    if (w === '--') return i + 1;
    if (takesNextWord(w, valued)) i++;
    i++;
  }
  return Math.min(i, args.length);
};
const takesNextWord = (w: string, valued: readonly string[]): boolean => {
  if (w.startsWith('--')) return !w.includes('=') && valued.some((v) => v.startsWith(w));
  for (let i = 1; i < w.length; i++) if (valued.includes(`-${w.charAt(i)}`)) return i === w.length - 1;
  return false;
};
/** Where the options end, or null when one of them matches `noCommand`: then the wrapper runs nothing. */
const optionsUnless = (args: readonly ShellWord[], valued: readonly string[], noCommand: RegExp): number | null => {
  const at = skipOptions(args, valued);
  return args.slice(0, at).some((a) => noCommand.test(a.text)) ? null : at;
};
const XARGS_TAKES_VALUE = ['-I', '-n', '-P', '-L', '-d', '-s', '-a', '-E'];
const PID_OPTION = /^(-[a-zA-Z]*p|--p)/;
/**
 * The options of strace the rules read. Any other (`-o`, `-E`, `-u`, a long name) may write to a file or a command, or change
 * what runs.
 */
const STRACE_READ = /^(--|-[cCdDfFhiknNqrtTvVwxyYzZ]*([eIsSpPabX].*)?)$/s;
const WRAPPERS: ReadonlyMap<string, Wrapper> = new Map(Object.entries<Wrapper>({
  // `coproc NAME while …`: the compound command after the name is what runs.
  coproc: (args) => (['if', 'while', 'until', 'for', 'case', 'select'].includes(args[1]?.raw ?? '') ? base('coproc', say('rule.coprocNamed')) : 0),
  flock: (args) => {
    const i = skipOptions(args, ['-w', '-E', '--timeout', '--wait', '--conflict-exit-code']) + 1;
    if (i >= args.length) return null;
    const w = args[i]!.text;
    return w === '-c' || w === '--command' ? base(w, say('rule.flockCode', { text: w })) : i;
  },
  taskset: (args) => {
    const at = optionsUnless(args, [], PID_OPTION);
    return at == null || at >= args.length ? null : at + 1;
  },
  chrt: (args) => {
    const at = optionsUnless(args, ['-T', '-P', '-D', '--sched-runtime', '--sched-period', '--sched-deadline'], PID_OPTION);
    // Some policies need no priority.
    return at != null && /^[0-9]+$/.test(args[at]?.text ?? '') ? at + 1 : at;
  },
  numactl: (args) => skipOptions(args, [
    '-i', '-w', '-p', '-P', '-c', '-N', '-C', '-m', '-S', '-f', '-o', '-L', '-M', '-I',
    '--interleave', '--weighted-interleave', '--preferred', '--preferred-many', '--cpubind', '--cpunodebind', '--physcpubind',
    '--membind', '--shm', '--file', '--offset', '--length', '--shmmode', '--shmid',
  ]),
  prlimit: (args) => skipOptions(args, ['-p', '-o', '--pid', '--output']),
  strace: (args) => {
    const at = skipOptions(args, ['-e', '-I', '-s', '-S', '-p', '-P', '-a', '-b', '-X']);
    const w = args.slice(0, at).find((a) => a.text.startsWith('-') && !STRACE_READ.test(a.text));
    return w != null ? base(w.text, say('rule.straceOption', { text: w.text })) : at;
  },
  command: (args) => optionsUnless(args, [], /^-p*[vV]/),
  builtin: (args) => skipOptions(args, []),
  nohup: (args) => skipOptions(args, []),
  setsid: (args) => skipOptions(args, []),
  nice: (args) => skipOptions(args, ['-n', '--adjustment']),
  ionice: (args) => optionsUnless(args, ['-c', '-n', '--class', '--classdata'], /^-t*[pPu]/),
  stdbuf: (args) => skipOptions(args, ['-i', '-o', '-e', '--input', '--output', '--error']),
  timeout: (args) => {
    const i = skipOptions(args, ['-s', '-k', '--signal', '--kill-after']);
    return i < args.length ? i + 1 : null;
  },
  time: (args) => {
    const at = skipOptions(args, ['-f', '--format', '-o', '--output']);
    const w = args.slice(0, at).find((a) => /^-[a-zA-Z]*[oa]/.test(a.text) || namesOneOf(longName(a.text) ?? '', ['output', 'append']));
    return w != null ? base(w.text, say('rule.timeWrites', { text: w.text })) : at;
  },
  env: (args) => {
    const split = args.find((a) => /^-[a-zA-Z]*S/.test(a.text) || namesOneOf(longName(a.text) ?? '', ['split-string']));
    if (split != null) return base(split.text, say('rule.envSplit'));
    let i = skipOptions(args, ['-u', '--unset', '-C', '--chdir', '-a', '--argv0']);
    // Some programs choose what to do by the name they are called: systemctl called `poweroff` powers off.
    const argv0 = args.slice(0, i).find((a) => /^-[iv0]*a/.test(a.text) || namesOneOf(longName(a.text) ?? '', ['argv0']));
    if (argv0 != null) return base(argv0.text, say('rule.envArgv0', { text: argv0.text }));
    // A lone `-` is env's `-i`, not the command it runs.
    if (args[i]?.text === '-') i++;
    const from = i;
    // env reads its words after the shell took the quotes off, and takes any name before a `=`.
    while (i < args.length && args[i]!.text.includes('=')) i++;
    if (i === args.length) return null;
    const changes = args.slice(from, i).find((a) => !shapesOutputOnly(a));
    return changes != null ? base(changes.raw, ENV_PREFIX_WHY()) : i;
  },
}));

const ASSIGNMENT = /^[A-Za-z_][A-Za-z0-9_]*\+?=/;

/**
 * The assignments before a command that change only how its output reads: a time zone by its name, a locale of UTF-8 or C.
 * ⚠ An allow-list of names and of values. A name that picks what runs or how it is read (PATH, LD_PRELOAD, PAGER, GIT_*,
 * BASH_ENV, IFS) never belongs here. A value that is a path makes libc read that file, and in some older charsets a
 * character's second byte is a backquote or a backslash, so a shell would read other code than the rules did.
 */
const OUTPUT_ONLY = [
  /^TZ=[A-Za-z][A-Za-z0-9_+-]*(\/[A-Za-z0-9_+-]+)*$/,
  /^(LANG|LC_(ALL|CTYPE|COLLATE|MESSAGES|TIME|NUMERIC|MONETARY|PAPER|NAME|ADDRESS|TELEPHONE|MEASUREMENT|IDENTIFICATION))=(C|POSIX|(C|[a-z]{2,3}_[A-Z]{2})\.(UTF-8|utf8))$/,
];
const shapesOutputOnly = (w: ShellWord): boolean => !w.dollar && !w.open && !w.glob && !w.brace && OUTPUT_ONLY.some((p) => p.test(w.text));

const PICKS_PROGRAM_WHY = (): string => say('rule.shellEnv');
/**
 * Names whose value is a program or code to run, or where one is looked for. An assignment that stays for the rest of the
 * line is asked for these only.
 * ⚠ Unlike the assignment before a command this is a deny-list, so that an ordinary variable (`D=…; …`) is not asked: a name
 * missing here goes by unasked.
 */
const PICKS_PROGRAM = new RegExp(
  '^('
  + 'PATH|LD_[A-Z0-9_]+|DYLD_[A-Z0-9_]+|GCONV_PATH|BASH_ENV|ENV|SHELL|PS4|PROMPT_COMMAND|PAGER|'
  + '[A-Z]+_PAGER|MANPAGER|LESSOPEN|LESSCLOSE|EDITOR|VISUAL|BROWSER|[A-Z]+_EDITOR|[A-Z]+_ASKPASS|'
  + 'GIT_(SSH|SSH_COMMAND|EXTERNAL_DIFF|EXEC_PATH|TEMPLATE_DIR|PROXY_COMMAND|SEQUENCE_EDITOR|'
  + 'CONFIG[A-Z0-9_]*)|RSYNC_RSH|PYTHON(PATH|HOME|STARTUP|BREAKPOINT)|NODE_(OPTIONS|PATH)|PERL5(LIB|'
  + 'OPT|DB)|PERLLIB|RUBY(OPT|LIB)|LUA_(PATH|CPATH|INIT)[0-9_]*|PHPRC|PHP_INI_SCAN_DIR|CLASSPATH|'
  + '(JAVA_TOOL|_JAVA|JDK_JAVA)_OPTIONS|ANSIBLE_(CONFIG|LIBRARY|BECOME[A-Z_]*|[A-Z_]+_PLUGINS)|'
  + 'TF_CLI_[A-Z0-9_a-z]+'
  + ')$',
);
/** Commands that take a name as an argument and set it as a variable of the shell. */
const DECLARES = new Set(['export', 'declare', 'typeset', 'readonly', 'local', 'unset', 'read', 'mapfile', 'readarray', 'getopts']);

/** Whether the name this word sets picks what runs — taken to, when the shell decides the name. */
const picksProgram = (w: ShellWord): boolean => {
  const name = w.text.replace(/[+[=].*$/s, '');
  return PICKS_PROGRAM.test(name) || (w.dollar && /[$`]/.test(name)) || (w.brace && name.includes('{'));
};

/** The word that sets, for the rest of the line, a variable that picks what runs. */
const persistentPick = (name: string, args: readonly ShellWord[]): ShellWord | undefined => {
  if (name === 'printf') {
    const v = args.findIndex((a) => a.text === '-v');
    return v < 0 ? undefined : args.slice(v + 1, v + 2).find(picksProgram);
  }
  if (!DECLARES.has(name)) return undefined;
  // A name reference (`-n`) is a way to PATH by another name; export's `-n` only stops exporting.
  const names = ['declare', 'typeset', 'local'].includes(name);
  return args.find((a) => picksProgram(a) || (names && /^-[a-zA-Z]*n/.test(a.text)));
};

/** Each kind of command that is always asked on an internal box, with the person's words for it. */
const ASK_KINDS: readonly [() => string, readonly string[]][] = [
  [() => say('rule.always.privilege'), ['sudo', 'sudoedit', 'su', 'doas', 'pkexec', 'runuser', 'sg', 'setpriv', 'chroot', 'nsenter', 'unshare', 'capsh', 'gosu', 'su-exec']],
  [() => say('rule.always.files'), [
    'rm', 'rmdir', 'unlink', 'mv', 'cp', 'dd', 'truncate', 'shred', 'ln', 'link', 'chmod', 'chown', 'chgrp', 'chattr', 'setfacl', 'chcon',
    'restorecon', 'setcap', 'install', 'rsync', 'tee', 'sponge', 'patch', 'rename', 'prename', 'mknod', 'cpio', 'fallocate',
  ]],
  [() => say('rule.always.editor'), ['vi', 'vim', 'nvim', 'nano', 'emacs', 'ed', 'ex', 'pico', 'joe', 'mcedit']],
  [() => say('rule.always.process'), ['kill', 'pkill', 'killall', 'reboot', 'shutdown', 'halt', 'poweroff', 'init', 'telinit', 'at', 'batch', 'atrm']],
  [() => say('rule.always.packages'), ['apt-get', 'aptitude', 'npx']],
  [() => say('rule.always.disk'), [
    'umount', 'fdisk', 'sfdisk', 'gdisk', 'parted', 'wipefs', 'mkswap', 'swapon', 'swapoff', 'losetup', 'blkdiscard', 'mdadm', 'cryptsetup',
    'resize2fs', 'tune2fs', 'e2fsck', 'xfs_repair', 'mke2fs',
  ]],
  [() => say('rule.always.accounts'), [
    'useradd', 'userdel', 'usermod', 'groupadd', 'groupdel', 'groupmod', 'gpasswd', 'adduser', 'deluser', 'addgroup', 'delgroup', 'chsh', 'chfn',
    'passwd', 'chpasswd', 'chage', 'newusers', 'vipw', 'vigr', 'visudo',
  ]],
  [() => say('rule.always.network'), ['ssh', 'scp', 'sftp', 'nc', 'ncat', 'netcat', 'socat', 'telnet', 'ftp', 'lftp', 'wget', 'aria2c', 'ssh-copy-id']],
  [() => say('rule.always.runs'), [
    'eval', 'exec', 'source', '.', 'xargs', 'parallel', 'watch', 'busybox', 'expect', 'script', 'systemd-run', 'systemd-inhibit', 'setarch',
    'linux32', 'linux64', 'ltrace', 'valgrind', 'unbuffer', 'fakeroot', 'runcon', 'cgexec', 'xvfb-run', 'dbus-run-session', 'start-stop-daemon',
  ]],
  [() => say('rule.always.database'), ['psql', 'mysql', 'mariadb', 'sqlite3', 'redis-cli', 'mongo', 'mongosh', 'clickhouse-client', 'cqlsh']],
  [() => say('rule.always.secrets'), ['sops', 'age', 'ansible-vault', 'ssh-keygen', 'ssh-add']],
  [() => say('rule.always.deploy'), ['ansible-galaxy', 'ansible-pull', 'ansible-console', 'iptables-restore', 'ip6tables-restore']],
];
const ASK_ALWAYS: ReadonlyMap<string, () => string> = new Map(ASK_KINDS.flatMap(([why, names]) => names.map((n) => [n, why] as const)));
const ASK_ALWAYS_PATTERN = /^((mkfs|fsck)(\..+)?|(lv|vg|pv)(create|remove|extend|reduce|resize|change|rename|move))$/;

/** The commands judged by their arguments on an internal box (beyond the read-only list's own constraints). */
const INTERNAL_CHECKS: ReadonlyMap<string, InternalCheck> = new Map<string, InternalCheck>([
  ['git', gitInternal],
  ['terraform', terraformInternal],
  ['ansible', ansibleInternal],
  ['ansible-playbook', playbookInternal],
  ['docker', dockerInternal('docker')],
  ['podman', dockerInternal('podman')],
  ['docker-compose', (args) => composeReasons('docker-compose', args)],
  ['systemctl', systemctlInternal],
  ['service', serviceInternal],
  ['gh', ghInternal],
  ['curl', curlInternal],
  ['tar', tarInternal],
  ['unzip', unzipInternal],
  ...(['gzip', 'gunzip', 'bzip2', 'bunzip2', 'xz', 'unxz', 'zstd', 'unzstd', 'lz4', 'unlz4', 'lzma', 'unlzma'] as const).map((n) => [n, compressorInternal(n)] as const),
  ['dpkg', dpkgInternal],
  ['apt', packageInternal('apt', APT_READS)],
  ['snap', packageInternal('snap', SNAP_READS)],
  ['pip', packageInternal('pip', PIP_READS)],
  ['pip3', packageInternal('pip3', PIP_READS)],
  ['npm', packageInternal('npm', NPM_READS)],
  ['yarn', packageInternal('yarn', YARN_READS)],
  ['pnpm', packageInternal('pnpm', PNPM_READS)],
  ['mount', mountInternal],
  ...(['iptables', 'ip6tables', 'iptables-legacy', 'ip6tables-legacy', 'iptables-nft', 'ip6tables-nft'] as const).map((n) => [n, iptablesInternal(n)] as const),
  ['nft', readsBy('nft', ['list', 'monitor', 'describe'], (what) => say('rule.readsButFirewall', { what }), false)],
  ['ufw', readsBy('ufw', ['status', 'show', 'version', 'app'], (what) => say('rule.readsButFirewall', { what }), false)],
  ['ip', ipInternal],
  ['sysctl', sysctlInternal],
  ...(['hostnamectl', 'timedatectl', 'localectl', 'loginctl'] as const).map((n) => [n, ctlInternal(n)] as const),
  ['crontab', crontabInternal],
  ['gcloud', gcloudInternal],
  ['gsutil', readsBy('gsutil', ['ls', 'cat', 'du', 'stat', 'hash', 'version', 'help'], (what) => say('rule.readsButRepo', { what }), false)],
  ['openssl', opensslInternal],
  ['perf', readsBy('perf', ['list', 'report', 'annotate', 'diff', 'evlist', 'top', 'version', 'help'], (what) => say('rule.readsButRuns', { what }))],
]);

const MAX_DEPTH = 4;

/** Commands that only read the files they are named: what a process substitution prints is data to them. Any other may run it as code. */
const PIPE_READERS = new Set([
  'cat', 'head', 'tail', 'wc', 'cmp', 'diff', 'comm', 'join', 'paste', 'cut', 'nl', 'tac', 'column', 'sort', 'uniq', 'grep', 'egrep', 'fgrep',
  'sed', 'awk', 'gawk', 'mawk', 'nawk', 'jq', 'md5sum', 'sha1sum', 'sha256sum',
]);
const namesPipe = (w: ShellWord): boolean => w.raw.startsWith('<(');

/**
 * The ask list's reasons for one simple command's words — none when nothing in it is on the list. `stdinRead`: its
 * standard input is a here-document whose body is judged as code ({@link heredocReasons}).
 */
function wordsReasons(words: readonly ShellWord[], depth: number, tmp = false, stdinRead = false): VerdictReason[] {
  if (depth > MAX_DEPTH) return [base(words[0]?.raw ?? '', DEEP_WHY())];
  let ws = [...words];
  // A reserved word that begins a compound command: the command after it is the one that runs.
  while (ws.length > 0 && ['!', 'if', 'then', 'else', 'elif', 'do', 'while', 'until'].includes(ws[0]!.raw)) ws = ws.slice(1);
  if (ws.length === 0) return [];
  // A loop's or a case's header, and the words that close them, run nothing.
  if (['for', 'select'].includes(ws[0]!.raw) && ws[1] != null && picksProgram(ws[1])) return [base(ws[1].raw, PICKS_PROGRAM_WHY())];
  if (['for', 'case', 'select', 'function'].includes(ws[0]!.raw) || (ws.length === 1 && ['fi', 'done', 'esac'].includes(ws[0]!.raw))) {
    return ws.some(namesPipe) ? [base('<(', PROC_SUBST_WHY())] : [];
  }
  let k = 0;
  while (k < ws.length && ASSIGNMENT.test(ws[k]!.raw)) k++;
  if (k === ws.length) return ws.filter(picksProgram).slice(0, 1).map((w) => base(w.raw, PICKS_PROGRAM_WHY()));
  const changes = ws.slice(0, k).find((w) => !shapesOutputOnly(w));
  if (changes != null) return [base(changes.raw, ENV_PREFIX_WHY())];
  const [first, ...args] = ws.slice(k) as [ShellWord, ...ShellWord[]];
  // A test (`[ -f x ]`, `[[ … ]]`) runs nothing; its brackets are not a wildcard.
  if (first.raw === '[' || first.raw === '[[') return [];
  if (first.dollar || first.glob || first.brace) return [base(first.raw, NAME_EXPANDS_WHY())];
  const name = first.text.substring(first.text.lastIndexOf('/') + 1);
  const picks = persistentPick(name, args);
  if (picks != null) return [base(picks.raw, PICKS_PROGRAM_WHY())];
  const wrapper = WRAPPERS.get(name);
  if (wrapper != null) {
    const at = wrapper(args);
    if (at == null || typeof at === 'number' && at >= args.length) return [];
    if (typeof at !== 'number') return [at];
    // `env -C` runs it in another directory.
    const moved = name === 'env' && args.slice(0, at).some((a) => /^-[a-zA-Z0-9]*C/.test(a.text) || namesOneOf(longName(a.text) ?? '', ['chdir']));
    return placed(moved && place != null ? { ...place, dirs: null } : place, () => wordsReasons(args.slice(at), depth + 1, tmp));
  }
  if (args.some(namesPipe) && !PIPE_READERS.has(name)) return [base('<(', PROC_SUBST_WHY())];
  const files =
    place == null || first.raw !== name ? null
    : name === 'tee' ? teeReasons(args)
    : (name === 'cp' || name === 'mv') && !tmp ? copyReasons(name === 'mv', args)
    : name === 'sed' ? sedInPlaceReasons(args)
    : null;
  if (files != null) return files;
  const always = ASK_ALWAYS.get(name) ?? (ASK_ALWAYS_PATTERN.test(name) ? () => say('rule.always.disk') : undefined);
  if (always != null) return [base(first.raw, say('rule.always', { name, always: always() }))];
  const interp = interpreterOf(name);
  const readsBody = stdinRead && POSIX_SHELLS.has(name) && shellTakesNoCode(args);
  const check = INTERNAL_CHECKS.get(name) ?? (readsBody ? () => [] : interp != null ? interpreterInternal(name, interp) : undefined);
  const listed = READ_ONLY_COMMANDS.get(name);
  // A file under /tmp run by its path, or — when the line names /tmp — a command off the list, or a file run by a path
  // relative to a directory that may be /tmp (ADR tw8cxi).
  const relative = first.text.includes('/') && !first.text.startsWith('/');
  const fromTmp = mentionsTmp(first) || (tmp && ((listed == null && !RUNS_NO_FILE.includes(name)) || relative)) ? [base(first.raw, TMP_WHY())] : [];
  if (check == null && (listed == null || !listed.constrained)) return fromTmp;
  // A command judged by its options: an argument the shell expands could become an option the string does not show.
  const expanding = args
    .filter((a, i) => (a.open || a.glob || a.brace) && !(name === 'terraform' && i > terraformSubAt(args)))
    .map((a) => base(a.raw, a.glob && !a.dollar ? GLOB_WHY() : EXPANDS_WHY()));
  return [...fromTmp, ...expanding, ...(check != null ? check(args, depth) : listed!.check(args))];
}

/** Whether a POSIX shell's words give it no `-c` code: it runs a script file or what its standard input holds. */
const shellTakesNoCode = (args: readonly ShellWord[]): boolean => {
  for (let i = 0; i < args.length; i++) {
    const w = args[i]!.text;
    if (w === '--' || w === '-' || !/^[-+]/.test(w)) return true;
    if (!w.startsWith('--') && w.substring(1).includes('c')) return false;
    i += shellValues(w);
  }
  return true;
};

const HEREDOC_EXPANDS_WHY = (): string => say('rule.heredocUnquoted');
/** Filters whose standard input is only data to them: a here-document into one is what `cat file |` into it is. */
const HEREDOC_READERS = new Set(['cat', 'head', 'tail', 'wc', 'cut', 'tr', 'paste', 'sort', 'uniq', 'grep', 'egrep', 'fgrep', 'sed', 'awk', 'gawk', 'mawk', 'nawk', 'jq']);
const HEREDOC_TO_WHY = (name: string) => say('rule.heredocTo', { name });

/**
 * The command that takes a simple command's here-documents, as written — after the reserved words that begin a compound
 * command and the assignments before it; null when there is none or its name is not literal.
 */
function heredocTaker(c: SimpleCommand): ShellWord | null {
  let ws = [...c.words];
  while (ws.length > 0 && ['!', 'if', 'then', 'else', 'elif', 'do', 'while', 'until'].includes(ws[0]!.raw)) ws = ws.slice(1);
  const first = ws.find((w) => !ASSIGNMENT.test(w.raw));
  return first == null || first.dollar || first.glob || first.brace ? null : first;
}

/** A here-document's taker that is a POSIX shell named without a path, whose body it may run as code. */
const heredocShell = (c: SimpleCommand): string | null => {
  const t = heredocTaker(c);
  return t != null && POSIX_SHELLS.has(t.text) ? t.text : null;
};

/**
 * The reasons a simple command's here-documents give (ADR wrbd47, ADR dehdgh). A body the shell expands is asked, with
 * no command to take it too. Any other is data to a filter, and code to a POSIX shell — judged like any command line, one level deeper.
 * Any other command that takes one, or a group, is asked, named: what it does with the body is its own.
 */
function heredocReasons(c: SimpleCommand, depth: number, tmp: boolean): VerdictReason[] {
  const docs = c.redirects.filter((r) => /^[0-9]*<<-?$/.test(r.op));
  if (docs.length === 0) return [];
  const taker = heredocTaker(c);
  const shell = heredocShell(c);
  return docs.flatMap((r) => {
    if (r.body == null) return [base('<<', HEREDOC_EXPANDS_WHY())];
    // With no command to take it the body is dropped; one whose name the shell decides is asked as that.
    if (taker == null) return c.words.length === 0 && c.closes != null ? [base(c.closes, HEREDOC_TO_WHY(c.closes))] : [];
    // tee's is judged with the file it writes.
    if (HEREDOC_READERS.has(taker.text) || (taker.text === 'tee' && place != null)) return [];
    if (shell == null) return [base(taker.raw, HEREDOC_TO_WHY(taker.text))];
    return internalReasonsAt(r.body, depth + 1, tmp).map((x) => ({ ...x, why: say('rule.heredocShell', { shell, why: x.why }) }));
  });
}

/** Whether a POSIX shell's standard input is, last of all its input redirections, a here-document whose body is read. */
function stdinIsReadBody(c: SimpleCommand): boolean {
  const last = c.redirects.filter((r) => /^0?</.test(r.op)).at(-1);
  return last != null && /^0?<<-?$/.test(last.op) && last.body != null && heredocShell(c) != null;
}

/** Commands off the read-only list that neither run nor read a file they are given — a path is only a name to them. */
const RUNS_NO_FILE = ['mkdir', 'touch', 'sleep', 'true', 'false', ':', 'test'];

/** Commands that change the directory the rest of the line runs in. */
const CHDIRS = ['cd', 'pushd', 'popd'];
/** A redirection that reads its target: an input, a here-string, or one opened to read and write. */
const READ_REDIRECT = /^[0-9]*(<|<>|<<<)$/;

/**
 * Whether one command of a line names /tmp other than as a file it writes (ADR tw8cxi): a redirection it reads from;
 * an assignment, a loop's words; the directory `cd` enters (or one the shell decides); the name of what runs; and any
 * argument of a command off the read-only list — but the code a POSIX shell's `-c` or ansible's command, shell or raw
 * module is given and a here-document's body a POSIX shell takes (read as a command line of its own, ADR wrbd47) and a
 * file curl writes (judged as a redirection).
 */
function namesTmp(c: SimpleCommand): boolean {
  if (c.redirects.some((r) => READ_REDIRECT.test(r.op) && mentionsTmp(r.target))) return true;
  return wordsNameTmp(c.words);
}

function wordsNameTmp(words: readonly ShellWord[]): boolean {
  let ws = [...words];
  while (ws.length > 0 && ['!', 'if', 'then', 'else', 'elif', 'do', 'while', 'until'].includes(ws[0]!.raw)) ws = ws.slice(1);
  if (ws.length === 0) return false;
  if (['for', 'case', 'select'].includes(ws[0]!.raw)) return ws.some(mentionsTmp);
  let k = 0;
  while (k < ws.length && ASSIGNMENT.test(ws[k]!.raw)) if (mentionsTmp(ws[k++])) return true;
  if (k === ws.length) return false;
  const [first, ...args] = ws.slice(k) as [ShellWord, ...ShellWord[]];
  if (mentionsTmp(first)) return true;
  const name = first.text.substring(first.text.lastIndexOf('/') + 1);
  if (CHDIRS.includes(name)) {
    return name === 'popd' || args.some((a) => a.dollar || a.open || a.glob || a.brace || a.text === '-' || /^~[-+]/.test(a.text) || mentionsTmp(a));
  }
  const wrapper = WRAPPERS.get(name);
  if (wrapper != null) {
    const at = wrapper(args);
    if (typeof at !== 'number') return args.some(mentionsTmp);
    return args.slice(0, at).some(mentionsTmp) || wordsNameTmp(args.slice(at));
  }
  if (READ_ONLY_COMMANDS.has(name) || RUNS_NO_FILE.includes(name) || (name === 'tee' && place != null)) return false;
  let read: (ShellWord | null)[] = [];
  if (POSIX_SHELLS.has(name)) {
    read = [args[shellCodeAt(args) ?? -1] ?? null];
  } else if (name === 'curl') {
    const s = scan(args, CURL_VALUE, CURL_LONG_VALUE);
    read = [...[...CURL_WRITES].map((c) => '-' + c), ...CURL_WRITES_LONG.map((l) => '--' + l)].flatMap((key) => s.values.get(key) ?? []);
  } else if (name === 'ansible') {
    const s = scan(args, ANSIBLE_VALUE, ANSIBLE_LONG_VALUE);
    const a = s.value.get('-a') ?? s.value.get('--args') ?? null;
    const mod = (s.value.get('-m') ?? s.value.get('--module-name') ?? null)?.text.replace(/^ansible\.(builtin|legacy)\./, '') ?? 'command';
    if (a != null && ['command', 'shell', 'raw'].includes(mod)) {
      // The directory the module runs its command in is no part of the command line it is given.
      let code = (literalJinja(a.text) ?? a.text).trim();
      let lead = '';
      while (ANSIBLE_FREE_FORM.test(code)) {
        lead += code.match(ANSIBLE_FREE_FORM)![0];
        code = code.replace(ANSIBLE_FREE_FORM, '');
      }
      if (namesTmpPath(lead)) return true;
      read = [a];
    }
  }
  // A value written into its option's word (`-a…`, `--args=…`) is a copy: the word is known by its raw text.
  const skipped = (w: ShellWord) => read.some((v) => v != null && (v === w || (v.raw === w.raw && v.text !== w.text)));
  return args.some((a) => !skipped(a) && mentionsTmp(a));
}

function internalReasonsAt(command: string, depth: number, tmp = false): VerdictReason[] {
  const read = readShell(command);
  if (!read.ok) return read.reasons;
  return placed(linePlace(place, read), () => readReasons(read, depth, tmp));
}

function readReasons(read: ShellRead & { ok: true }, depth: number, tmp: boolean): VerdictReason[] {
  const inTmp = tmp || read.commands.some(namesTmp);
  // A command substitution's code runs first, in the same directory: judged as a line of its own, one level deeper (ADR ks4p2m).
  const inner = read.substitutions.flatMap((code) =>
    internalReasonsAt(code, depth + 1, inTmp).map((r) => ({ ...r, why: say('rule.inSubstitution', { why: r.why }) })),
  );
  return oncePerPart([
    ...read.commands.flatMap((c) => {
      writer++;
      return placed(place == null ? null : { ...place, stdin: readStdin(c) }, () => [
        ...redirectReasons(c),
        ...wordsReasons(c.words, depth, inTmp, stdinIsReadBody(c)),
        ...heredocReasons(c, depth, inTmp),
      ]);
    }),
    ...inner,
  ]);
}

/**
 * The ask list's reasons for a command on an internal box (ADR rq4vj8): none when no command it runs — each command of
 * a pipeline, a list, a loop or a group, and the command a wrapper (`timeout`, `env`, `nohup`) or `ansible -m shell`
 * runs — is on the ask list, and it writes no file but where a push would not be asked either (ADR n6wq3f). What the rules cannot read is asked. A line that names
 * /tmp, or runs in a directory under it, asks every command off the read-only list in it (ADR tw8cxi).
 */
function internalReasons(command: string, cwd?: string): VerdictReason[] {
  const start = cwd == null || !/^(\/|~$|~\/)/.test(cwd) ? null : { start: cwd, dirs: [cwd], fetches: false, runs: new Set<string>(), given: [] };
  return readingBoxLine(command, () => placed(start, () => internalReasonsAt(command, 0, cwd != null && namesTmpPath(cwd))));
}

// ---------------------------------------------------------------- lines of reads (ADR rq4vj8, ADR hv3n8c)

/**
 * Names a line may set and read back: ones no program and no shell gives a meaning (`path` and its like are zsh's PATH).
 * ⚠ An allow-list: IFS, HOME, PATH, PAGER or GIT_* would change what the rest of the line runs or how it is read.
 */
const LINE_NAME = /^(?!.*path$)([a-z_][a-z0-9_]*|[A-Z][A-Z0-9]?|DIR|FILE|LOG|BASE|ROOT|APP|SRC)$/;
const SECRET_VARIABLE = /pass|pwd|secret|token|key|cred|auth/i;
/** A line's assignment at its very start, which always runs in the shell of the rest, to a value the shell leaves as written. */
const LEADING_ASSIGNMENT = /^[ \t\n]*([A-Za-z_][A-Za-z0-9_]*)=([A-Za-z0-9_.\/~:@%+,-]+|'[A-Za-z0-9_.\/:@%+,-]+'|"[A-Za-z0-9_.\/:@%+,-]+")[ \t]*(?:;(?!;)|&&|\n)/;

const VARIABLE_WHY = (): string => say('rule.unsetVariable');
const TEST_WHY = (): string => say('rule.testArithmetic');
const XARGS_WHY = (): string => say('rule.xargs');
const LOOP_WHY = (): string => say('rule.loop');
const INPUT_WHY = (): string => say('rule.inputDevice');
const unlistedWhy = (name: string) => say('rule.notListed', { name });

/** What a line gives its variables: the names it sets, and the values known as written. */
interface LineVars {
  names: ReadonlySet<string>;
  values: ReadonlyMap<string, string>;
}

/** The names one simple command sets for the rest of the line. */
function namesSet(c: SimpleCommand): string[] {
  const ws = withoutReserved(c.words);
  if (ws[0]?.raw === 'for') return ws[1] != null ? [ws[1].raw] : [];
  const read = ws[0]?.raw === 'IFS=' ? 1 : 0;
  if (ws[read]?.raw === 'read') return ws.slice(read + 1).map((w) => w.raw);
  return ws.every((w) => ASSIGNMENT.test(w.raw)) ? ws.map((w) => w.raw.replace(/\+?=.*$/s, '')) : [];
}

const withoutReserved = (words: readonly ShellWord[]): ShellWord[] => {
  let k = 0;
  while (k < words.length && ['!', 'if', 'then', 'else', 'elif', 'do', 'while'].includes(words[k]!.raw)) k++;
  return words.slice(k);
};

function lineVars(command: string, commands: readonly SimpleCommand[], outer: LineVars): LineVars {
  const set = commands.flatMap(namesSet);
  const values = new Map([...outer.values].filter(([name]) => !set.includes(name)));
  for (let rest = command, m = LEADING_ASSIGNMENT.exec(rest); m != null; rest = rest.slice(m[0].length), m = LEADING_ASSIGNMENT.exec(rest)) {
    const name = m[1]!;
    if (LINE_NAME.test(name) && set.filter((n) => n === name).length === 1) values.set(name, m[2]!.replace(/['"]/g, ''));
  }
  return { names: new Set([...outer.names, ...set.filter((n) => LINE_NAME.test(n) && !SECRET_VARIABLE.test(n))]), values };
}

/** The word with the variables whose values are known written out — as it was when one is not, or its quoting could hide one. */
function known(w: ShellWord, vars: LineVars): ShellWord {
  if (!w.dollar || w.vars.length === 0 || /['\\]/.test(w.raw)) return w;
  let whole = true;
  const text = w.text.replace(/\$(?:\{([A-Za-z_][A-Za-z0-9_]*)\}|([A-Za-z_][A-Za-z0-9_]*))/g, (m: string, a?: string, b?: string) => {
    const v = vars.values.get(a ?? b!);
    if (v === undefined) whole = false;
    return v ?? m;
  });
  return !whole || text.includes('$') ? w : { ...w, text, dollar: false, open: false, vars: [] };
}

const variableReasons = (words: readonly ShellWord[], vars: LineVars): VerdictReason[] =>
  words.filter((w) => w.vars.some((v) => !vars.names.has(v) && !vars.values.has(v))).map((w) => base(w.raw, VARIABLE_WHY()));

const shellDecides = (w: ShellWord): boolean => w.dollar || w.open || w.glob || w.brace;

/** For a command whose first word that is no option is a program: its options that take the next word, or the next two. */
const PROGRAM_VALUED: ReadonlyMap<string, { one: RegExp; two?: RegExp }> = new Map<string, { one: RegExp; two?: RegExp }>([
  ['sed', { one: /^-[nrEsuz]*l$|^--l[a-z-]*$/ }],
  ...['awk', 'gawk', 'mawk', 'nawk'].map((n) => [n, { one: /^-[A-Za-z]*[vFeWZ]$|^--(a|fi|so)[a-z-]*$/ }] as const),
  ['jq', { one: /^-[A-Za-z]*L$|^--(indent|library-path)$/, two: /^--(arg|argjson|slurpfile|rawfile)$/ }],
]);
const SED_SCRIPT_OPTION = /^-[nrEsuz]*e|^--e/;

/** Whether the program of a command of {@link PROGRAM_VALUED} is written before `args[i]`. An option's value is not one. */
function programBefore(name: string, args: readonly ShellWord[], i: number): boolean {
  const valued = PROGRAM_VALUED.get(name)!;
  for (let j = 0; j < i; j++) {
    const w = args[j]!;
    if (name === 'sed' && SED_SCRIPT_OPTION.test(w.text)) return j + 1 < i || !/^(-[nrEsuz]*e|--e[a-z]*)$/.test(w.text);
    if (valued.two?.test(w.text)) j += 2;
    else if (valued.one.test(w.text)) j++;
    else if (!w.text.startsWith('-') && !w.glob) return true;
  }
  return false;
}

/**
 * Whether the names an unquoted wildcard becomes cannot be an option of the command: they begin as the word does, or — for
 * find, whose actions are whole words — end as no action does. For the first few names a word's place alone decides.
 */
function globKeepsPlace(name: string, args: readonly ShellWord[], i: number): boolean {
  const a = args[i]!;
  if (['uniq', 'date', 'hostname', 'openssl', 'ssh-keygen'].includes(name)) return false;
  if (PROGRAM_VALUED.has(name) && !programBefore(name, args, i)) return false;
  if (!/^[-*?[\]]/.test(a.text)) return true;
  const end = /[^*?[\]]*$/.exec(a.text)![0];
  return name === 'find' && end !== '' && !FIND_ACTIONS.some((f) => f.endsWith(end));
}

/** A quoted variable as the file openssl's `-in` or ssh-keygen's `-f` opens: one word whatever it holds, and never an option. */
const isFileValue = (name: string, args: readonly ShellWord[], i: number): boolean => {
  const w = args[i]!;
  const option = args[i - 1]?.text ?? '';
  return (name === 'openssl' ? option === '-in' : name === 'ssh-keygen' && /^-[lv]*f$/.test(option)) && w.vars.length > 0 && /^"\$[^"$`\\]*"$/.test(w.raw);
};

const S_CLIENT_INPUT_WHY = (): string => say('rule.sClientInput');
/** s_client sends what it reads to the service: unasked only when it is given nothing. */
function sentInputReasons(c: SimpleCommand): VerdictReason[] {
  if (!c.words.some((w, i) => w.text === 'openssl' && c.words[i + 1]?.text === 's_client')) return [];
  const input = c.redirects.filter((r) => /^0?</.test(r.op)).at(-1);
  const nothing = input != null ? /^0?<$/.test(input.op) && input.target?.raw === '/dev/null' : c.fedBy?.words.length === 1 && c.fedBy.words[0]!.raw === 'echo';
  return nothing ? [] : [base('s_client', S_CLIENT_INPUT_WHY())];
}

/** The reasons of a read-only command of the list for its arguments. */
function argumentReasons(name: string, rule: CommandRule, args: readonly ShellWord[]): VerdictReason[] {
  if (!rule.constrained) return [];
  const words = name === 'find' ? withoutReadingExec(args) : args;
  return [
    ...words.flatMap((a, i) =>
      isFileValue(name, words, i) ? [] : a.dollar || a.open || a.brace ? [base(a.raw, EXPANDS_WHY())] : a.glob && !globKeepsPlace(name, words, i) ? [base(a.raw, GLOB_WHY())] : [],
    ),
    ...rule.check(words),
  ];
}

const readsWhateverItIsGiven = (w: ShellWord | undefined): boolean =>
  w != null && !shellDecides(w) && READ_ONLY_COMMANDS.get(w.text)?.constrained === false;

/** find's words without each `-exec` that runs a command of the list no argument can make write; any other stays, and is asked. */
function withoutReadingExec(args: readonly ShellWord[]): ShellWord[] {
  const out: ShellWord[] = [];
  for (let i = 0; i < args.length; i++) {
    if (['-exec', '-execdir'].includes(args[i]!.text) && readsWhateverItIsGiven(args[i + 1])) {
      const end = args.findIndex((a, j) => j > i + 1 && (a.text === ';' || (a.text === '+' && args[j - 1]!.text === '{}')));
      if (end > 0 && !args.slice(i, end).some(shellDecides)) {
        i = end;
        continue;
      }
    }
    out.push(args[i]!);
  }
  return out;
}

const TEST_OPERATORS = new Set(['=', '==', '!=', '<', '>', '-eq', '-ne', '-lt', '-le', '-gt', '-ge', '-nt', '-ot', '-ef', '-a', '-o', ')']);
const QUOTED_PARTS = /\\.|'[^']*'|"(?:[^"\\]|\\.)*"/gs;

/** Whether a word of `test` or `[` could become `-v` before a word it then reads as arithmetic. */
function mayBecomeTestOption(args: readonly ShellWord[], i: number): boolean {
  const w = args[i]!;
  if (/^"?\$[?#$!]"?$/.test(w.raw)) return false;
  if (w.brace || (w.glob && /^[-*?[\]]/.test(w.text))) return true;
  if (!w.dollar) return false;
  // Outside double quotes, and as "$@", it can become several words, the option and its operand both.
  if (/\$\{?@/.test(w.raw) || w.raw.replace(QUOTED_PARTS, '').includes('$')) return true;
  const next = args[i + 1];
  return next != null && (shellDecides(next) || !TEST_OPERATORS.has(next.text));
}

/**
 * What only holds a line together — a condition, a pause, a limit on another command — and reads or changes nothing itself.
 * Null for a name that is none of them.
 */
function glueReasons(name: string, args: readonly ShellWord[], vars: LineVars, depth: number): VerdictReason[] | null {
  switch (name) {
    case 'true':
    case 'false':
    case 'sleep':
      return [];
    case 'set':
      return args.filter((a) => shellDecides(a) || !/^([-+][eux]+|[-+][eux]*o|pipefail|errexit|nounset|xtrace)$/.test(a.text)).map((a) => base(a.raw, unlistedWhy('set')));
    case '[':
    case '[[':
    case 'test': {
      const words = name === '[' && args.at(-1)?.text === ']' ? args.slice(0, -1) : args;
      // `-v` and the numbers of `[[` are arithmetic, whose array subscripts run a command substitution.
      return words
        .filter((a, i) => a.text === '-v' || a.text === '-R' || (name === '[[' ? a.dollar || /^-(eq|ne|lt|le|gt|ge)$/.test(a.text) : mayBecomeTestOption(words, i)))
        .map((a) => base(a.raw, TEST_WHY()));
    }
    case 'printf': {
      const format = args[0]?.text === '--' ? 1 : 0;
      // `-v` and `%n`, a length before its `n` included, set a variable.
      return args
        .filter((a, i) => a.text.startsWith('-v') || (i <= format && shellDecides(a)) || (i === format && /%[^%A-Za-z]*[hjlLtz]*n/.test(a.text)))
        .map((a) => base(a.raw, unlistedWhy('printf')));
    }
    case 'timeout': {
      const at = WRAPPERS.get('timeout')!(args) as number | null;
      if (at == null) return [];
      const decided = args.slice(0, at).filter(shellDecides).map((a) => base(a.raw, EXPANDS_WHY()));
      return [...decided, ...lineReasons(args.slice(at), vars, depth + 1)];
    }
    case 'xargs': {
      let i = 0;
      while (i < args.length && args[i]!.text.startsWith('-')) {
        const w = args[i]!.text;
        if (/^-([0rt]+|[nPL][0-9]+|d.+|I(\{\}|%))$|^--(null|no-run-if-empty|(max-args|max-procs|max-lines)=[0-9]+)$/.test(w)) i++;
        else if (/^-[nPLd]$/.test(w) || (w === '-I' && ['{}', '%'].includes(args[i + 1]?.text ?? ''))) i += 2;
        else return [base(args[i]!.raw, XARGS_WHY())];
      }
      const decided = args.slice(0, i).filter(shellDecides).map((a) => base(a.raw, EXPANDS_WHY()));
      const run = args[i];
      if (run == null || readsWhateverItIsGiven(run)) return decided;
      return [...decided, base(run.raw, READ_ONLY_COMMANDS.has(run.text) ? XARGS_WHY() : unlistedWhy(run.text))];
    }
    default:
      return null;
  }
}

/** The reasons for one simple command's words — none when it is a read of the list, or shapes the line around one. */
function lineReasons(words: readonly ShellWord[], vars: LineVars, depth: number): VerdictReason[] {
  if (depth > MAX_DEPTH) return [base(words[0]?.raw ?? '', DEEP_WHY())];
  const ws = withoutReserved(words);
  if (ws.length === 0 || (ws.length === 1 && ['fi', 'done'].includes(ws[0]!.raw))) return [];
  // Only a loop over what `read` takes ends by itself.
  if (words.some((w, i) => i < words.length - ws.length && w.raw === 'while')) {
    const from = ws[0]!.raw === 'IFS=' ? 1 : 0;
    const names = ws.slice(from + 1).filter((w) => w.raw !== '-r');
    return ws[from]?.raw === 'read' && names.length > 0 && names.every((w) => LINE_NAME.test(w.raw)) ? [] : [base('while', LOOP_WHY())];
  }
  if (ws[0]!.raw === 'for') {
    if (ws.length < 4 || !LINE_NAME.test(ws[1]!.raw) || ws[2]!.raw !== 'in') return [base('for', LOOP_WHY())];
    return variableReasons(ws.slice(3), vars);
  }
  let k = 0;
  while (k < ws.length && ASSIGNMENT.test(ws[k]!.raw)) k++;
  const stays = k === ws.length;
  const changes = ws.slice(0, k).find((w) => !shapesOutputOnly(w) && !(stays && LINE_NAME.test(w.raw.replace(/=.*$/s, ''))));
  if (changes != null) return [base(changes.raw, ENV_PREFIX_WHY())];
  if (stays) return variableReasons(ws, vars);
  const first = ws[k]!;
  const args = ws.slice(k + 1).map((w) => known(w, vars));
  const bracket = first.raw === '[' || first.raw === '[[';
  if (!bracket && shellDecides(first)) return [base(first.raw, NAME_EXPANDS_WHY())];
  const name = first.text;
  if (name === 'sudo') return [base('sudo', say('rule.sudo'))];
  const unknown = variableReasons(args, vars);
  const glue = glueReasons(name, args, vars, depth);
  if (glue != null) return [...unknown, ...glue];
  const rule = READ_ONLY_COMMANDS.get(name) ?? SHOWS_IN_PART.get(name);
  return rule === undefined ? [base(name, unlistedWhy(name))] : [...unknown, ...argumentReasons(name, rule, args)];
}

/** What a command's redirections do beyond reading: none for a descriptor joined to another, output thrown away, or a file read. */
function lineRedirectReasons(c: SimpleCommand, vars: LineVars): VerdictReason[] {
  return c.redirects.flatMap((r) => {
    const op = r.op.replace(/^[0-9]+/, '');
    const t = r.target;
    if (t == null) return [base(r.op, WRITE_REDIRECT_WHY())];
    if (op === '<<' || op === '<<-') {
      if (r.body == null) return [base('<<', HEREDOC_EXPANDS_WHY())];
      const taker = heredocTaker(c);
      return taker != null && HEREDOC_READERS.has(taker.text) ? [] : [base(taker?.raw ?? '<<', HEREDOC_TO_WHY(taker?.text ?? ''))];
    }
    if (op === '<<<') return variableReasons([t], vars);
    if ((op === '>&' || op === '<&') && /^[0-9-]$/.test(t.raw)) return [];
    if (t.raw === '/dev/null' && op !== '<>') return [];
    // bash opens a connection for a path under /dev/tcp.
    if (op === '<') return shellDecides(t) || /(^|\/)(dev|tcp|udp)\//.test(t.text) ? [base(t.raw, INPUT_WHY())] : [];
    return [base(r.op, WRITE_REDIRECT_WHY())];
  });
}

/**
 * The read-only list's reasons for a command line: none when every command it runs — of a pipeline, a list, a group, a
 * loop, a condition, a command substitution — is a read-only command of the list, and it writes no file. It is asked for
 * what it does, or for what the reader cannot follow, never for how it is written (ADR hv3n8c).
 */
function listReasons(command: string, depth = 0, outer: LineVars = { names: new Set(), values: new Map([['HOME', '~']]) }): VerdictReason[] {
  if (depth > MAX_DEPTH) return [base('$(', DEEP_WHY())];
  const read = readShell(command);
  if (!read.ok) return read.reasons;
  if (read.commands.length === 0 && read.substitutions.length === 0) return [base('', say('rule.empty'))];
  const vars = lineVars(command, read.commands, outer);
  return oncePerPart([
    ...(read.background ? [base('&', BACKGROUND_WHY())] : []),
    ...read.commands.flatMap((c) => [...lineRedirectReasons(c, vars), ...sentInputReasons(c), ...lineReasons(c.words, vars, depth)]),
    ...read.substitutions.flatMap((code) => listReasons(code, depth + 1, vars).map((r) => ({ ...r, why: say('rule.inSubstitution', { why: r.why }) }))),
  ]);
}

// ---------------------------------------------------------------- sudo

/** sudo as the text alone shows it: a word after the line's start, a space or a separator — asked even inside data. */
const SUDO_WORD = /(^|[\s;&|(`])sudo(\s|$)/;
/** sudo in code the rules cannot read: after a quote or a path too. */
const SUDO_UNREAD = /(^|[^A-Za-z0-9_.-])sudo(?![A-Za-z0-9_.-])/;

/**
 * Whether the line runs sudo (ADR k2sp8w) — such a command is asked every time and never remembered. Read off every
 * command the line runs: named by a path, quoted, or inside code another command may run (`bash -c`, `eval`,
 * `ansible -a`, a here-document). Code the rules cannot read is judged by its text.
 */
export function runsSudo(code: string, depth = 0): boolean {
  if (SUDO_WORD.test(code)) return true;
  const read = depth > MAX_DEPTH ? null : readShell(code);
  if (read == null || !read.ok) return SUDO_UNREAD.test(code);
  return read.substitutions.some((s) => runsSudo(s, depth + 1)) || read.commands.some((c) => wordsRunSudo(c.words, depth) || inputRunsSudo(c, code, depth));
}

function wordsRunSudo(words: readonly ShellWord[], depth: number): boolean {
  if (depth > MAX_DEPTH) return words.some((w) => SUDO_UNREAD.test(w.text));
  let ws = words;
  while (ws.length > 0 && ['!', 'if', 'then', 'else', 'elif', 'do', 'while', 'until'].includes(ws[0]!.raw)) ws = ws.slice(1);
  while (ws.length > 0 && ASSIGNMENT.test(ws[0]!.raw)) ws = ws.slice(1);
  if (ws.length === 0) return false;
  const name = fileName(ws[0]!.text);
  const args = ws.slice(1);
  if (name === 'sudo') return true;
  const wrapper = WRAPPERS.get(name);
  const at = wrapper != null ? wrapper(args) : name === 'xargs' ? skipOptions(args, XARGS_TAKES_VALUE) : null;
  if (typeof at === 'number') return wordsRunSudo(args.slice(at), depth + 1);
  // A wrapper that answers with a reason runs something the rules did not read: every word it is given is looked at.
  if ((wrapper != null && at == null) || runsNothingGiven(name, args)) return false;
  return args.some((a) => runsSudo(a.text, depth + 1) || (a.text.startsWith('--') && a.text.includes('=') && runsSudo(a.text.slice(a.text.indexOf('=') + 1), depth + 1)));
}

/** Whether what a command is given on its standard input — a here-document, a here-string, a piped echo — runs sudo, were it code. */
function inputRunsSudo(c: SimpleCommand, code: string, depth: number): boolean {
  const ws = ranWords(c.words);
  const name = ws[0] == null ? '' : fileName(ws[0].text);
  if (HEREDOC_READERS.has(name) || (ws.length > 0 && runsNothingGiven(name, ws.slice(1)))) return false;
  for (const r of c.redirects) {
    if (/^[0-9]*<<-?$/.test(r.op) && (r.body == null ? SUDO_UNREAD.test(code) : runsSudo(r.body, depth + 1))) return true;
    if (r.op.endsWith('<<<') && r.target != null && runsSudo(r.target.text, depth + 1)) return true;
  }
  const fed = c.fedBy == null ? undefined : printed(c.fedBy);
  return fed !== undefined && runsSudo(fed, depth + 1);
}

/** Whether a command runs none of the words or input it is given: by its name, or used as a read of the list. */
function runsNothingGiven(name: string, args: readonly ShellWord[]): boolean {
  const rule = READ_ONLY_COMMANDS.get(name) ?? SHOWS_IN_PART.get(name);
  return RUNS_NO_FILE.includes(name) || GIVEN_NO_CODE.has(name) || (rule != null && rule.check(args).length === 0);
}

// ---------------------------------------------------------------- the judgement

function alwaysAskReasons(text: string, patterns: readonly string[]): VerdictReason[] {
  const out: VerdictReason[] = [];
  for (const p of new Set(patterns)) {
    if (p !== '' && text.includes(p)) {
      out.push({ part: p, why: say('rule.alwaysAsk', { pattern: p }), source: 'always-ask' });
    }
  }
  return out;
}

/**
 * Judges one command line (ADR i0qt3s, ADR o4wn7s §2 (2) — there is no mode that skips it; ADR rq4vj8). In order: an
 * always-ask pattern found in it asks, whatever else holds; a line that runs only read-only commands of the list runs
 * (`read-only`); on an internal box, a command with nothing in it on the ask list runs (`internal`); a remembered
 * approval of this exact string runs it (`remembered`); anything else asks.
 */
export function judgeCommand(command: string, opts: CommandRuleOptions): CommandJudgement {
  const always = alwaysAskReasons(command, opts.alwaysAsk);
  const listed = listReasons(command);
  const internal = opts.kind === 'fleet' && listed.length > 0;
  let reasons: VerdictReason[];
  const outer = trustedOrgs;
  // A value that is not one host and one owner trusts nothing: it could only be a mistake, or a pattern smuggled into the expression.
  trustedOrgs = (opts.trustedGitOrgs ?? []).filter((org): org is string => typeof org === "string" && GIT_ORG.test(org));
  try {
    reasons = internal ? internalReasons(command, opts.cwd) : listed;
  } finally {
    trustedOrgs = outer;
  }
  if (always.length > 0) return { verdict: 'ask', reasons: [...always, ...reasons] };
  if (reasons.length === 0) return { verdict: 'auto', reasons: [], autoBecause: internal ? 'internal' : 'read-only' };
  if (opts.remembered) return { verdict: 'auto', reasons: [], autoBecause: 'remembered' };
  return { verdict: 'ask', reasons };
}

/** The files a command may write that runs with no ask at all, for the app to see on the host where they are (ADR n6wq3f). */
export function unaskedWrites(command: string, opts: CommandRuleOptions): WrittenFile[] {
  written = [];
  writer = 0;
  if (judgeCommand(command, opts).autoBecause !== 'internal') return [];
  const seen = new Set<string>();
  const key = (f: WrittenFile) => `${f.by} ${f.entry} ${f.path}`;
  return written.filter((f) => !seen.has(key(f)) && (seen.add(key(f)), true));
}

// A hidden name is where a login shell, ssh, systemd's user units, git's hooks and most tools' settings and keys are; the
// ones let through are read by no program on the box by itself.
const HARMLESS_HIDDEN = /^\.(github|gitignore|dockerignore|editorconfig)$/i;
const SYSTEM_DIR = /^\/(etc|usr|bin|sbin|lib|lib32|lib64|boot|dev|proc|sys|run|var\/(spool|run))(\/|$)/i;
const HOME_BIN = /^(~|\/root|\/home\/[^/]+)\/bin(\/|$)/i;
export const SECRET_NAME =
  /^(([^/]*[._-])?(secrets?|credentials?|passwords?|passwd|shadow)(\.(json|ya?ml|env|txt|ini|conf|cfg|properties|toml|enc|age|gpg))*|id_(rsa|dsa|ecdsa|ed25519)|[^/]*\.(env|pem|key|p12|pfx|jks|keystore|kdbx))$/i;

/** Why a file written at `path` is asked wherever it is: it changes a login or what runs by itself, or holds secrets. Null for any other. */
export function weightyFile(path: string): string | null {
  const names = path.split('/').filter((n) => n !== '' && n !== '.' && n !== '~');
  if (names.some((n) => SECRET_NAME.test(n))) return say('rule.secretFile');
  if (SYSTEM_DIR.test(path) || HOME_BIN.test(path) || names.some((n) => n.startsWith('.') && !HARMLESS_HIDDEN.test(n))) {
    return say('rule.loginFile');
  }
  return null;
}

/** Whether `path` names a file under `dir` as both are written. `~` and an absolute path are never told to be the same place, and `/` is no start directory. */
function writtenInside(path: string, dir: string): boolean {
  const root = (p: string): string | null => (p.startsWith('/') ? '/' : p === '~' || p.startsWith('~/') ? '~' : null);
  const parts = (p: string): string[] => p.split('/').filter((n) => n !== '' && n !== '.');
  const d = parts(dir);
  const p = parts(path);
  if (root(dir) === null || root(dir) !== root(path) || d.length === 0 || path.endsWith('/') || /\/\.$/.test(path)) return false;
  return !d.includes('..') && !p.includes('..') && p.length > d.length && d.every((n, i) => n === p[i]);
}

/**
 * Judges a file operation by path (`sftp_list`, `sftp_read`, `sftp_write`, `remote_pull`, `remote_push`): a list or a
 * read runs unless an always-ask pattern is in the path. A write runs only on an internal box, inside the start directory,
 * and not on a {@link weightyFile}; any other is asked. What is written to an internal box is judged by its content too,
 * where it is known ({@link scriptReasons}).
 */
export function judgePath(op: 'read' | 'write' | 'list', path: string, opts: PathRuleOptions): CommandJudgement {
  const always = alwaysAskReasons(path, opts.alwaysAsk);
  const reasons = op === 'write' ? writeReasons(path, opts) : [];
  if (op === 'write' && opts.kind === 'fleet' && opts.content !== undefined) reasons.push(...scriptReasons(path, opts.content));
  if (always.length > 0) return { verdict: 'ask', reasons: [...always, ...reasons] };
  if (reasons.length === 0) return { verdict: 'auto', reasons: [], autoBecause: op === 'write' ? 'internal' : 'read-only' };
  return { verdict: 'ask', reasons };
}

function writeReasons(path: string, opts: PathRuleOptions): VerdictReason[] {
  if (opts.kind !== 'fleet' || opts.dir === undefined || !writtenInside(path, opts.dir)) {
    return [base(path, say('rule.writesFile'))];
  }
  const weighty = weightyFile(path);
  return weighty === null ? [] : [base(path, weighty)];
}

// ---------------------------------------------------------------- a pushed script's content (ADR s8kd3v)

const SCRIPT_NAME = /\.(sh|bash|dash|zsh|ksh)$/i;
const SCRIPT_SHEBANG = /^#![^\n]*[/ \t](sh|bash|dash|ash|zsh|ksh)([ \t\r\n]|$)/;
/** How much of a script is read, and how long a line — one that goes on through an open quote included: beyond it is data. */
const SCRIPT_BYTES = 256 * 1024;
const SCRIPT_LINE_CHARS = 4000;
const SHOWN_LINES = 8;
const SHOWN_CHARS = 200;

/**
 * The commands whose reasons count inside a script: another account, deletion, stopping something, accounts and disks, a
 * connection elsewhere, secrets, a change of what a box runs. What only writes, copies, installs or cannot be read is not here.
 */
const SCRIPT_ASKS: ReadonlySet<string> = new Set([
  'sudo', 'sudoedit', 'su', 'doas', 'pkexec', 'runuser',
  'rm', 'rmdir', 'unlink', 'shred', 'truncate', 'dd',
  'kill', 'pkill', 'killall', 'reboot', 'shutdown', 'halt', 'poweroff', 'init', 'telinit',
  'umount', 'mount', 'fdisk', 'sfdisk', 'gdisk', 'parted', 'wipefs', 'mkswap', 'blkdiscard', 'cryptsetup',
  'useradd', 'userdel', 'usermod', 'groupadd', 'groupdel', 'adduser', 'deluser', 'passwd', 'chpasswd', 'visudo',
  'ssh', 'scp', 'sftp', 'nc', 'ncat', 'netcat', 'socat', 'telnet', 'ftp', 'lftp', 'ssh-copy-id',
  'sops', 'age', 'ansible-vault', 'ssh-keygen', 'ssh-add',
  'systemctl', 'service', 'crontab', 'sysctl', 'iptables', 'ip6tables', 'nft', 'ufw',
  'terraform', 'ansible', 'ansible-playbook', 'ansible-pull', 'gh', 'gcloud', 'gsutil',
]);
const CONTAINER_ASKS = /^(up|down|start|stop|restart|kill|rm|rmi|pause|unpause|prune|push|stack|swarm)$/;
/** Those that count only with one of these words: building, copying or reading does not. */
const SCRIPT_ASKS_WITH: ReadonlyMap<string, RegExp> = new Map([
  ['git', /^(push|clean|reset)$/],
  ['docker', CONTAINER_ASKS],
  ['podman', CONTAINER_ASKS],
  ['docker-compose', CONTAINER_ASKS],
]);
const LOCAL_URL = /^(https?:\/\/)?(?![^/?#]*@)(localhost|127\.0\.0\.1|\[::1\])([:/]|$)/;
/** A word rsync reads as a place on another host. */
const RSYNC_REMOTE = /^(rsync:\/\/|[^-\/:][^\/:]*:)/;
const rsyncRemote = (w: ShellWord): boolean => RSYNC_REMOTE.test(w.text.replace(/\$\{[^}]*\}/g, 'x'));
const FUNCTION_NAME = /(?:^|\n)[ \t]*(?:function[ \t]+)?([A-Za-z_][A-Za-z0-9_-]*)[ \t]*\(\)/g;
const HEREDOC_START = /^<<(<|(-?)[ \t]*(?:'([^'\n]+)'|"([^"\n]+)"|\\?([A-Za-z0-9_.-]+)))/;

interface ScriptLine {
  /** The number of its first line. */
  at: number;
  text: string;
  /** Its here-documents: the delimiter, and the body with the number of the line before it. */
  docs: { word: string; at: number; body: string }[];
}

/** A script cut where a command can begin: a line with those it goes on in — an open quote, a last backslash — and its here-documents apart. */
function scriptLines(text: string): ScriptLine[] {
  const raw = text.split('\n').map((l) => l.replace(/\r$/, ''));
  const out: ScriptLine[] = [];
  // Where each line is last, as it is and without its first tabs: whether a delimiter comes at all, without a search to the end.
  const lastAt = [raw, raw.map((l) => l.replace(/^\t+/, ''))].map((ls) => ({ ls, at: new Map(ls.map((l, k) => [l, k])) }));
  let i = 0;
  while (i < raw.length) {
    const from = i;
    let quote = '';
    let ansi = false;
    let whole = '';
    let closed = false;
    const starts: { word: string; tabs: boolean }[] = [];
    while (!closed && i < raw.length && whole.length + raw[i]!.length <= SCRIPT_LINE_CHARS) {
      const l = raw[i]!;
      whole += (i === from ? '' : '\n') + l;
      i++;
      let goesOn = false;
      for (let k = 0; k < l.length; k++) {
        const ch = l[k]!;
        if (quote === "'") {
          if (ansi && ch === '\\') k++;
          else if (ch === "'") quote = '';
        } else if (ch === '\\') {
          goesOn = k === l.length - 1;
          k++;
        } else if (quote === '"') {
          if (ch === '"') quote = '';
        } else if (ch === "'" || ch === '"') {
          quote = ch;
          ansi = k > 0 && l[k - 1] === '$';
        } else if (ch === '#' && (k === 0 || ' \t;&|('.includes(l[k - 1]!))) {
          break;
        } else if (ch === '<' && l[k + 1] === '<') {
          const m = HEREDOC_START.exec(l.slice(k, k + SHOWN_CHARS));
          if (m != null && m[1] !== '<') starts.push({ word: m[3] ?? m[4] ?? m[5]!, tabs: m[2] === '-' });
          k += m != null ? m[0].length - 1 : 1;
        }
      }
      closed = quote === '' && !goesOn;
    }
    if (!closed) {
      // Too long, or never closed: an open quote is read as a stray one, on its own line only.
      if (quote !== '') i = from + 1;
      else if (i === from) i++;
      continue;
    }
    const line: ScriptLine = { at: from + 1, text: whole, docs: [] };
    for (const s of starts) {
      const { ls, at } = lastAt[s.tabs ? 1 : 0]!;
      if ((at.get(s.word) ?? -1) < i) break;
      let j = i;
      while (ls[j] !== s.word) j++;
      line.docs.push({ word: s.word, at: i, body: raw.slice(i, j).join('\n') });
      i = j + 1;
    }
    out.push(line);
  }
  return out;
}

/** The first reason that counts of one command of a script, `own` being the names of the script's functions; null when none does. */
function weightyWords(words: readonly ShellWord[], own: ReadonlySet<string>, depth: number): VerdictReason | null {
  if (depth > MAX_DEPTH) return null;
  let ws = [...words];
  while (ws.length > 0 && ['!', 'if', 'then', 'else', 'elif', 'do', 'while', 'until'].includes(ws[0]!.raw)) ws = ws.slice(1);
  while (ws.length > 0 && ASSIGNMENT.test(ws[0]!.raw)) ws = ws.slice(1);
  const first = ws[0];
  if (first == null || first.dollar || first.glob || first.brace) return null;
  const args = ws.slice(1);
  const name = first.text.substring(first.text.lastIndexOf('/') + 1);
  if (own.has(name)) return null;
  if (name === 'exec') return weightyWords(args.slice(skipOptions(args, ['-a'])), own, depth + 1);
  // Before the wrappers: theirs stops at a variable env sets, and what counts here is the command after it.
  if (name === 'env') {
    let at = skipOptions(args, ['-u', '--unset', '-C', '--chdir', '-a', '--argv0']);
    while (at < args.length && (args[at]!.text === '-' || args[at]!.text.includes('='))) at++;
    return weightyWords(args.slice(at), own, depth + 1);
  }
  const wrapper = WRAPPERS.get(name);
  if (wrapper != null) {
    const at = wrapper(args);
    return typeof at === 'number' ? weightyWords(args.slice(at), own, depth + 1) : null;
  }
  if (name === 'xargs') return weightyWords(args.slice(skipOptions(args, XARGS_TAKES_VALUE)), own, depth + 1);
  if (name === 'find') {
    if (args.some((a) => a.text === '-delete')) return base('-delete', say('rule.findDelete'));
    const at = args.findIndex((a) => ['-exec', '-execdir', '-ok', '-okdir'].includes(a.text));
    return at < 0 ? null : weightyWords(args.slice(at + 1), own, depth + 1);
  }
  if (POSIX_SHELLS.has(name)) {
    const at = shellCodeAt(args);
    return at == null || args[at] == null ? null : weightyCode(args[at]!.text, own, depth + 1);
  }
  if (name === 'curl') {
    const s = scan(args, CURL_VALUE, CURL_LONG_VALUE);
    const sends = ['d', 'F', 'T'].some((c) => s.short.has(c)) || s.long.some((l) => /^(data|form|json|upload-file)/.test(l));
    return sends && !args.some((a) => LOCAL_URL.test(a.text)) ? base(first.raw, say('rule.curlSends')) : null;
  }
  if (name === 'rsync') return args.some(rsyncRemote) ? base(first.raw, say('rule.rsyncRemote')) : null;
  // `kill -0` only asks whether the process is there.
  if (name === 'kill' && args[0]?.text === '-0') return null;
  const needed = SCRIPT_ASKS_WITH.get(name);
  if (needed != null ? !args.some((a) => needed.test(a.text)) : !SCRIPT_ASKS.has(name)) return null;
  return wordsReasons([first, ...args], depth).find((r) => r.why !== EXPANDS_WHY() && r.why !== GLOB_WHY() && r.why !== TMP_WHY()) ?? null;
}

/** The first reason that counts of a line of a script. Of a line the rules do not read, what comes before its first substitution is. */
function weightyCode(code: string, own: ReadonlySet<string>, depth: number): VerdictReason | null {
  if (depth > MAX_DEPTH) return null;
  let read = readShell(code);
  if (!read.ok) {
    const cut = code.search(/`|[$<>]\(/);
    if (cut <= 0) return null;
    read = readShell(code.slice(0, cut).replace(/["']$/, ''));
    if (!read.ok) return null;
  }
  for (const c of read.commands) {
    const r = weightyWords(c.words, own, depth);
    if (r != null) return r;
  }
  for (const s of read.substitutions) {
    const r = weightyCode(s, own, depth + 1);
    if (r != null) return r;
  }
  return null;
}

function weightyLines(text: string, before: number, own: ReadonlySet<string>): { at: number; line: string; reason: VerdictReason }[] {
  return scriptLines(text).flatMap((l) => {
    const code = [l.text, ...l.docs.map((d) => d.word)].join('\n');
    const reason = weightyCode(code, own, 0);
    if (reason != null) {
      const lines = l.text.split('\n');
      const k = Math.max(0, lines.findIndex((x) => x.includes(reason.part)));
      let end = k;
      while (end < lines.length - 1 && lines[end]!.endsWith('\\')) end++;
      const line = lines.slice(k, end + 1).map((x, n) => (n < end - k ? x.slice(0, -1) : x)).join(' ');
      return [{ at: before + l.at + k, line, reason }];
    }
    if (l.docs.length === 0) return [];
    const read = readShell(code);
    return read.ok && read.commands.some((c) => heredocShell(c) != null) ? l.docs.flatMap((d) => weightyLines(d.body, before + d.at, own)) : [];
  });
}

const shownLine = (line: string): string => {
  const t = line.replace(/[ \t]+/g, ' ').replace(/^ | $/g, '');
  return t.length <= SHOWN_CHARS ? t : t.slice(0, SHOWN_CHARS).replace(/[\ud800-\udbff]$/, '') + '…';
};

/**
 * The lines of a pushed shell script that are asked wherever they are typed: none for a file that is no shell script by its
 * name or its first line. It catches a mistake, not what is hidden: code in another language, a name or a command a variable
 * holds and a line the rules do not read are passed over. `run`: the line that writes it gives it to a shell, whatever its name.
 */
function scriptReasons(path: string, content: Uint8Array, run = false): VerdictReason[] {
  if (!run && !SCRIPT_NAME.test(path) && !(content[0] === 0x23 && content[1] === 0x21)) return [];
  let text = new TextDecoder('utf-8', { ignoreBOM: true }).decode(content.subarray(0, SCRIPT_BYTES));
  if (!run && !SCRIPT_NAME.test(path) && !SCRIPT_SHEBANG.test(text)) return [];
  if (content.length > SCRIPT_BYTES) text = text.slice(0, text.lastIndexOf('\n') + 1);
  const own = new Set([...text.matchAll(FUNCTION_NAME)].map((m) => m[1]!));
  const lines = new Map<string, VerdictReason>();
  for (const f of readingBoxLine(null, () => weightyLines(text, 0, own))) {
    const part = shownLine(f.line);
    if (!lines.has(part)) lines.set(part, base(part, say('rule.scriptLine', { line: f.at, why: f.reason.why })));
  }
  const all = [...lines.values()];
  return all.length <= SHOWN_LINES ? all : [...all.slice(0, SHOWN_LINES), base('', say('rule.scriptMore', { n: all.length - SHOWN_LINES }))];
}
