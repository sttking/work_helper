// The sandbox's `ssh`, `scp` and `secret` — quring's own commands for a conversation's 원격 서버 and its secret slots
// (docs/spec/remote_dirs.md RD-C2, RD-C3; docs/spec/sandbox.md SBX-I18).
//
// There is no OpenSSH in this image and no network path to any server: each command is one PC call quring makes on the
// remote-call door (QUVI_REMOTE_URL, with the conversation's QUVI_REMOTE_TOKEN), judged by quring's command rules and run
// by the maker's desktop app. This file keeps its own copy of the few constants of the wire it needs (quvi-desktop's
// contracts/src/remote.ts), because the sandbox does not build that package.
//
// Pure functions first (argument parsing, the outcome of an answer — `test/remote.test.mjs` runs them), then the calls.

import { readFileSync, statSync, writeFileSync } from 'node:fs';
import { basename as localBasename, join, posix } from 'node:path';

/**
 * What the container is given: the door's address (no path) and the conversation's token; and, with each command, the
 * conversation's remote servers as they were when it started — the door's list (`currentDirs`) is read first.
 */
export const ENV = { url: 'QUVI_REMOTE_URL', token: 'QUVI_REMOTE_TOKEN', dirs: 'QUVI_REMOTE_DIRS' };
/** An alias (RD-C1). */
export const ALIAS = /^[a-z0-9][a-z0-9-]{0,31}$/;
/** `REMOTE_PUSH_MAX_BYTES` of the contract — 20 MB. */
export const PUSH_MAX_BYTES = 20 * 1024 * 1024;
/** `SECRET_NAME` of the contract. */
export const SECRET_NAME = /^[A-Z][A-Z0-9_]{0,63}$/;
/** `SECRET_ABOUT_MAX` of the contract. */
export const SECRET_ABOUT_MAX = 500;
/** `SECRET_PREFIX_MAX` of the contract. */
export const SECRET_PREFIX_MAX = 64;
/** The statuses after which a call changes no more. */
export const TERMINAL = new Set(['done', 'failed', 'rejected', 'expired']);
/** How often a call's outcome is asked for. */
export const POLL_MS = 1_000;
/** Polls that may fail in a row (quring restarting, a blip) before the command gives up (RD-A20). */
export const POLL_RETRIES = 10;

const P = '[remote]';

// The sentences are quring-agent's (src/main/resources/words). The door gives them in the language of the person the
// conversation is for; `words.json` is the English copy, for what is said when the door gave none.
const ENGLISH = JSON.parse(readFileSync(new URL('./words.json', import.meta.url), 'utf8'));
let spoken = ENGLISH;

/** Says what follows in the door's `words`; a sentence it does not give stays English. */
export function speak(given) {
  spoken = { ...ENGLISH, ...(given && typeof given === 'object' ? given : {}) };
}

const fill = (sentence, values) => sentence.replace(/\{(\w+)\}/g, (hole, name) => (name in values ? String(values[name]) : hole));

/** A sentence, each of its own lines after the command's mark; a value is put in as it is. */
export function tell(key, values = {}) {
  return fill(spoken[key].replace(/^/gm, `${P} `), values);
}

/** The last stderr line of every call (RD-C2) — the conversation screen reads it. */
export function mark(id, verdict, status) {
  return `⟦remote ${id} ${verdict === 'auto' ? 'auto' : 'ask'} ${status}⟧`;
}

// ---------------------------------------------------------------- the conversation's remote servers

/**
 * The remote servers the command's env gives, or null when the conversation has none. The door and the token are the
 * container's; the directories are the command's copy — `currentDirs` asks the door for the list as it is now.
 */
export function readDirs(env) {
  const url = env[ENV.url];
  const token = env[ENV.token];
  if (!url || !token) return null;
  let dirs = [];
  try {
    const parsed = JSON.parse(env[ENV.dirs] || '[]');
    if (Array.isArray(parsed)) dirs = parsed.filter((d) => d && typeof d.alias === 'string');
  } catch {
    dirs = [];
  }
  if (dirs.length === 0) return null;
  return { url: url.replace(/\/+$/, ''), token, dirs };
}

export function noDirsText() {
  return tell('shim.noDirs');
}

export function aliasList(dirs) {
  if (dirs.length === 0) return tell('shim.noneAttached');
  const lines = dirs.map((d) => `  ${d.alias}  ${d.host ?? '?'}:${d.dir ?? '~'}`);
  return `${tell('shim.list')}\n${lines.join('\n')}`;
}

export function unknownAliasText(alias, dirs) {
  return `${tell('shim.unknownAlias', { alias })}\n${aliasList(dirs)}`;
}

/** What `user@alias` gets — the account a command runs as is quring's and the server owner's, never the agent's. */
export function accountText(alias) {
  return tell('shim.account', { alias });
}

// ---------------------------------------------------------------- ssh

export const sshUsage = () => tell('shim.sshUsage');

/** Why a secret slot's name is refused. */
export function badSecretNameText(name) {
  return tell('shim.badSecretName', { name });
}

/** OpenSSH flags an agent habitually passes that change nothing here. `-o` takes a value. */
const SSH_IGNORED = new Set(['T', 'q', 'n']);
/** OpenSSH flags that would open something this command does not have, and why. */
const SSH_REFUSED = {
  L: 'shim.noForwardL',
  R: 'shim.noForwardR',
  D: 'shim.noSocks',
  W: 'shim.noStdioForward',
  J: 'shim.noJump',
  t: 'shim.noTerminal',
  N: 'shim.noBareConnection',
  f: 'shim.noBackground',
  A: 'shim.noAgentForward',
  X: 'shim.noX11',
  Y: 'shim.noX11',
  i: 'shim.noKey',
  p: 'shim.noPort',
  F: 'shim.noConfig',
};

/**
 * `ssh` 's arguments → `{alias, command, secrets?}` (command null: read it from stdin) or `{error}`.
 * Words after the destination are joined with spaces, as OpenSSH does — the remote shell splits them again.
 * `--secret NAME[,NAME…]` (or `--secret=…`, repeatable) names the conversation's secret slots the command reads as `$NAME`.
 */
export function parseSshArgs(argv) {
  let i = 0;
  const secrets = [];
  while (i < argv.length) {
    const a = argv[i];
    if (a === '--') {
      i++;
      break;
    }
    if (a === '--secret' || a.startsWith('--secret=')) {
      let value = a.slice('--secret='.length);
      if (a === '--secret') {
        if (i + 1 >= argv.length) return { error: `${tell('shim.secretNameMissing')}\n${sshUsage()}` };
        value = argv[++i];
      }
      for (const name of value.split(',')) {
        if (!SECRET_NAME.test(name)) return { error: badSecretNameText(name) };
        if (!secrets.includes(name)) secrets.push(name);
      }
      i++;
      continue;
    }
    if (!a.startsWith('-') || a === '-') break;
    // A cluster: -qT, -oBatchMode=yes, -L8080:h:80.
    for (let j = 1; j < a.length; j++) {
      const f = a[j];
      if (SSH_IGNORED.has(f)) continue;
      if (f === 'o') {
        if (j === a.length - 1) {
          if (i + 1 >= argv.length) return { error: `${tell('shim.valueMissing', { flag: '-o' })}\n${sshUsage()}` };
          i++;
        }
        break; // the rest of the word is -o's value
      }
      if (f === 'l') return { error: accountText('<alias>') };
      if (f in SSH_REFUSED) return { error: tell(SSH_REFUSED[f], { flag: f }) };
      return { error: `${tell('shim.badFlag', { command: 'ssh', flag: f })}\n${sshUsage()}` };
    }
    i++;
  }
  if (i >= argv.length) return { error: sshUsage(), usage: true };
  const dest = argv[i];
  const rest = argv.slice(i + 1);
  if (dest.startsWith('ssh://')) return { error: tell('shim.noSshUrl') };
  const at = dest.lastIndexOf('@');
  if (at >= 0) return { error: accountText(dest.slice(at + 1) || '<alias>') };
  const command = rest.length ? rest.join(' ') : null;
  return { alias: dest, command, ...(secrets.length ? { secrets } : {}) };
}

// ---------------------------------------------------------------- secret

export const secretUsage = () => tell('shim.secretUsage');

/** `secret` 's arguments → `{name, about, startsWith?}` or `{error}`. */
export function parseSecretArgs(argv) {
  const words = [];
  let about = null;
  let startsWith = null;
  for (let i = 0; i < argv.length; i++) {
    const a = argv[i];
    const long = (flag) => {
      if (a.startsWith(flag + '=')) return { value: a.slice(flag.length + 1) };
      if (a !== flag) return null;
      if (i + 1 >= argv.length) return { error: `${tell('shim.valueMissing', { flag })}\n${secretUsage()}` };
      return { value: argv[++i] };
    };
    const ab = long('--about');
    if (ab) {
      if (ab.error) return { error: ab.error };
      about = ab.value;
      continue;
    }
    const sw = long('--starts-with');
    if (sw) {
      if (sw.error) return { error: sw.error };
      startsWith = sw.value;
      continue;
    }
    if (a.startsWith('-')) return { error: `${tell('shim.noSecretOption', { flag: a })}\n${secretUsage()}` };
    words.push(a);
  }
  if (words.length === 0) return { error: secretUsage(), usage: true };
  if (words.length > 1) return { error: `${tell('shim.oneSecret')}\n${secretUsage()}` };
  const name = words[0];
  if (!SECRET_NAME.test(name)) return { error: badSecretNameText(name) };
  if (about == null || about.trim() === '') return { error: `${tell('shim.aboutMissing')}\n${secretUsage()}` };
  if (about.length > SECRET_ABOUT_MAX || /[\u0000-\u001f\u007f-\u009f]/.test(about.trim())) {
    return { error: tell('shim.badAbout', { max: SECRET_ABOUT_MAX }) };
  }
  if (startsWith != null && (startsWith.length > SECRET_PREFIX_MAX || /[\u0000-\u001f\u007f-\u009f]/.test(startsWith))) {
    return { error: tell('shim.badPrefix', { max: SECRET_PREFIX_MAX }) };
  }
  return { name, about: about.trim(), ...(startsWith ? { startsWith } : {}) };
}

/** What `secret` says while the person is asked. */
export function secretAskingLine(name) {
  return tell('shim.secretAsking', { name });
}

// ---------------------------------------------------------------- scp

export const scpUsage = () => tell('shim.scpUsage');

const SCP_IGNORED = new Set(['p', 'q', 'C']);

/**
 * `alias:path` → `{alias, path}`, a local path → null. As OpenSSH reads it: a colon before any slash makes it remote.
 * `user@alias:path` → `{alias, path, user}`.
 */
export function splitRemote(arg) {
  const colon = arg.indexOf(':');
  if (colon <= 0) return null;
  const slash = arg.indexOf('/');
  if (slash >= 0 && slash < colon) return null;
  let host = arg.slice(0, colon);
  const path = arg.slice(colon + 1);
  const at = host.lastIndexOf('@');
  const user = at >= 0 ? host.slice(0, at) : null;
  if (at >= 0) host = host.slice(at + 1);
  return { alias: host, path, ...(user != null ? { user } : {}) };
}

/** `scp` 's arguments → `{op: 'pull'|'push', alias, path, local}` or `{error}`. */
export function parseScpArgs(argv) {
  const words = [];
  let opts = true;
  for (let i = 0; i < argv.length; i++) {
    const a = argv[i];
    if (opts && a === '--') {
      opts = false;
      continue;
    }
    if (opts && a.startsWith('-') && a !== '-') {
      for (let j = 1; j < a.length; j++) {
        const f = a[j];
        if (SCP_IGNORED.has(f)) continue;
        if (f === 'o') {
          if (j === a.length - 1) {
            if (i + 1 >= argv.length) return { error: `${tell('shim.valueMissing', { flag: '-o' })}\n${scpUsage()}` };
            i++;
          }
          break;
        }
        if (f === 'r') return { error: tell('shim.noRecursive') };
        if (f === 'P') return { error: tell('shim.noPort', { flag: f }) };
        if (f === 'i') return { error: tell('shim.noKey') };
        if (f === 'J') return { error: tell('shim.noJump') };
        if (f === '3') return { error: tell('shim.noServerCopy') };
        return { error: `${tell('shim.badFlag', { command: 'scp', flag: f })}\n${scpUsage()}` };
      }
      continue;
    }
    words.push(a);
  }
  if (words.length < 2) return { error: scpUsage(), usage: true };
  if (words.length > 2) return { error: `${tell('shim.oneFile')}\n${scpUsage()}` };
  const [src, dst] = words;
  if (src.startsWith('scp://') || dst.startsWith('scp://')) return { error: tell('shim.noScpUrl') };
  const from = splitRemote(src);
  const to = splitRemote(dst);
  for (const r of [from, to]) if (r && r.user != null) return { error: accountText(r.alias || '<alias>') };
  if (from && to) return { error: `${tell('shim.bothRemote')}\n${scpUsage()}` };
  if (!from && !to) return { error: `${tell('shim.noneRemote')}\n${scpUsage()}` };
  if (from) {
    if (from.path === '' || from.path.endsWith('/')) return { error: tell('shim.pullPathMissing', { alias: from.alias }) };
    return { op: 'pull', alias: from.alias, path: from.path, local: dst };
  }
  return { op: 'push', alias: to.alias, path: to.path, local: src };
}

/** Where a pulled file lands: into `local`, or into the directory `local` names under the remote file's name. */
export function pullTarget(local, remotePath, isDir) {
  if (isDir || local.endsWith('/')) return join(local, posix.basename(remotePath));
  return local;
}

/** Where a pushed file goes: `alias:` or `alias:dir/` take the local file's name, as scp does. */
export function pushPath(remotePath, local) {
  if (remotePath === '' || remotePath.endsWith('/')) return remotePath + localBasename(local);
  return remotePath;
}

// ---------------------------------------------------------------- the outcome

/** The one line said once while the person is asked, from the judgement's reasons. */
export function askingLine(judgement) {
  const why = (judgement?.reasons ?? []).map((r) => r?.why).filter((w) => typeof w === 'string' && w !== '');
  return `${tell('shim.asking')}${why.length ? ' — ' + why.join(' · ') : ''}`;
}

/**
 * A terminal answer → what the command writes and its exit status. `pull` answers carry the file, which the caller
 * writes; here only the streams and the status.
 */
export function outcome(answer) {
  const out = { stdout: '', stderr: '', exitCode: 255 };
  const status = answer?.status;
  if (status === 'done' || status === 'failed') {
    out.stdout = answer.stdout ?? '';
    out.stderr = answer.stderr ?? '';
    if (answer.cut > 0) out.stderr += `${nl(out.stderr)}${tell('shim.cut', { bytes: answer.cut })}\n`;
    if (status === 'failed' && answer.error) out.stderr += `${nl(out.stderr)}${P} ${answer.error}\n`;
    out.exitCode = typeof answer.exitCode === 'number' ? answer.exitCode : status === 'failed' ? 1 : 0;
    return out;
  }
  if (status === 'rejected') {
    const reason = typeof answer.reason === 'string' && answer.reason.trim() !== '' ? answer.reason.trim() : spoken['shim.noReason'];
    out.stderr = `${tell('shim.rejected', { reason })}\n`;
    return out;
  }
  if (status === 'expired') {
    out.stderr = `${tell('shim.expired')}\n`;
    return out;
  }
  out.stderr = `${tell('shim.unknownStatus', { status })}\n`;
  return out;
}

function nl(s) {
  return s === '' || s.endsWith('\n') ? '' : '\n';
}

/** An HTTP answer that is not a call → one line. 401 is a token that does not carry the conversation's remote servers. */
export function httpErrorText(status, body) {
  if (body && typeof body === 'object' && typeof body.refused === 'string') return `${P} ${body.refused}`;
  if (status === 401) return tell('shim.tokenRefused');
  const line = typeof body === 'string' ? body.split('\n').find((l) => l.trim() !== '') : body?.reason ?? body?.message;
  return `${tell('shim.httpError', { status })}${line ? ': ' + String(line).trim().slice(0, 300) : ''}`;
}

// ---------------------------------------------------------------- the calls

async function request(ctx, method, path, body) {
  let res;
  try {
    res = await fetch(`${ctx.url}/remote${path}`, {
      method,
      headers: { Authorization: `Bearer ${ctx.token}`, ...(body ? { 'Content-Type': 'application/json' } : {}) },
      ...(body ? { body: JSON.stringify(body) } : {}),
    });
  } catch (e) {
    const cause = e?.cause?.code || e?.cause?.message || e?.message || String(e);
    return { network: tell('shim.unreachable', { error: cause }) };
  }
  const text = await res.text().catch(() => '');
  let parsed = text;
  try {
    parsed = JSON.parse(text);
  } catch {
    // one line of text
  }
  if (!res.ok) return { error: httpErrorText(res.status, parsed), status: res.status };
  if (parsed && typeof parsed === 'object' && parsed.ok === false) return { error: httpErrorText(res.status, parsed) };
  if (!parsed || typeof parsed !== 'object' || typeof parsed.id !== 'string') return { error: tell('shim.unreadAnswer') };
  return { answer: parsed };
}

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

/** Writes everything, then exits — a large stdout is not cut by an early exit. */
export function finish(stdout, stderr, code) {
  const done = () => process.exit(code);
  const err = () => (stderr ? process.stderr.write(stderr, done) : done());
  if (stdout) process.stdout.write(stdout, err);
  else err();
}

/**
 * Makes one call (`/exec`, `/pull`, `/push`) and waits for its outcome. Says once when the person is asked, and always
 * ends with the call's mark — on a signal too (the Bash tool's timeout), with the status it had then.
 *
 * @returns the terminal answer, or never (it exits) on an error after the call was made
 */
export async function call(ctx, route, body, { asking = askingLine } = {}) {
  const never = () => new Promise(() => {}); // `finish` exits
  const first = await request(ctx, 'POST', `/${route}`, body);
  if (!first.answer) {
    finish('', (first.network || first.error) + '\n', 255);
    return never();
  }
  let answer = first.answer;
  const id = answer.id;
  let verdict = answer.judgement?.verdict;
  let asked = false;
  const markLine = () => mark(id, verdict, answer.status) + '\n';
  const stop = () =>
    finish('', `${tell('shim.stopped')}\n${markLine()}`, 255);
  process.once('SIGTERM', stop);
  process.once('SIGINT', stop);
  process.once('SIGHUP', stop);
  let misses = 0;
  for (;;) {
    if (answer.judgement?.verdict) verdict = answer.judgement.verdict;
    if (answer.status === 'asking' && !asked) {
      asked = true;
      process.stderr.write(asking(answer.judgement) + '\n');
    }
    if (TERMINAL.has(answer.status)) break;
    await sleep(POLL_MS);
    const next = await request(ctx, 'GET', `/calls/${encodeURIComponent(id)}`);
    if (next.answer) {
      answer = next.answer;
      misses = 0;
      continue;
    }
    // A 4xx (the turn ended, the call is unknown) does not change by asking again; a 5xx or no answer may.
    if (next.status !== undefined && next.status < 500) {
      finish('', `${next.error}\n${markLine()}`, 255);
      return never();
    }
    if (++misses > POLL_RETRIES) {
      finish('', `${next.network || next.error}\n${tell('shim.toldLater')}\n${markLine()}`, 255);
      return never();
    }
  }
  for (const s of ['SIGTERM', 'SIGINT', 'SIGHUP']) process.removeListener(s, stop);
  return { answer, markLine: markLine() };
}

/**
 * The conversation's remote servers as the door says now (`GET /remote/dirs`), or null when it has none: its maker
 * attaches and takes them off while a turn runs, so a command started earlier must not act on its env's copy. When the
 * door does not answer, the env's copy — the door judges the alias again on the call itself. The door's answer also sets
 * the language of every sentence after it (`speak`), so a command asks this before it says anything.
 */
export async function currentDirs(env, fetchImpl = fetch) {
  const url = env[ENV.url];
  const token = env[ENV.token];
  if (!url || !token) return readDirs(env);
  const base = url.replace(/\/+$/, '');
  try {
    const res = await fetchImpl(`${base}/remote/dirs`, { headers: { Authorization: `Bearer ${token}` } });
    if (res.ok) {
      const body = await res.json();
      speak(body?.words);
      if (body && Array.isArray(body.dirs)) {
        const dirs = body.dirs.filter((d) => d && typeof d.alias === 'string');
        return dirs.length ? { url: base, token, dirs } : null;
      }
    }
  } catch {
    // the env's copy below
  }
  return readDirs(env);
}

/** The directories, the alias, or a refusal before any call. */
export function contextOf(ctx, alias) {
  if (!ctx) return { error: noDirsText() };
  if (!ALIAS.test(alias) || !ctx.dirs.some((d) => d.alias === alias)) return { error: unknownAliasText(alias, ctx.dirs) };
  return { ctx };
}

/** `contextOf` over the env's copy alone. */
export function context(env, alias) {
  return contextOf(readDirs(env), alias);
}

/** Reads the file to push, or a refusal. */
export function readPush(local) {
  let st;
  try {
    st = statSync(local);
  } catch (e) {
    return { error: e.code === 'ENOENT' ? tell('shim.noFile', { path: local }) : `${P} ${local}: ${e.message}` };
  }
  if (st.isDirectory()) return { error: tell('shim.isDirectory', { path: local }) };
  if (!st.isFile()) return { error: tell('shim.notRegular', { path: local }) };
  if (st.size > PUSH_MAX_BYTES) return { error: tell('shim.tooBig', { path: local, size: st.size }) };
  return { content: readFileSync(local) };
}

/** Writes a pulled file. */
export function writePull(local, remotePath, contentBase64) {
  let isDir = false;
  try {
    isDir = statSync(local).isDirectory();
  } catch {
    isDir = false;
  }
  const target = pullTarget(local, remotePath, isDir);
  try {
    writeFileSync(target, Buffer.from(contentBase64, 'base64'));
  } catch (e) {
    return { error: tell('shim.notWritten', { path: target, error: e.message }) };
  }
  return { target };
}
