#!/usr/bin/node --no-warnings
// `scp <alias>:<path> <local>` and `scp <local> <alias>:<path>` — one file into or out of one of the conversation's
// 원격 서버, as one PC call quring makes and the maker's desktop app runs (RD-C2). 20 MB each way; the remote path
// stays inside the directory (quring and the app hold that line). Not OpenSSH's scp: one file, one side remote.
//
// The interpreter is named — see `ssh.mjs`.

import { aliasList, call, contextOf, currentDirs, finish, noDirsText, outcome, parseScpArgs, pushPath, readPush, tell, writePull } from './remote.mjs';

const dirs = await currentDirs(process.env);
const parsed = parseScpArgs(process.argv.slice(2));
if (parsed.error) {
  finish('', `${parsed.error}\n${parsed.usage ? (dirs ? aliasList(dirs.dirs) : noDirsText()) + '\n' : ''}`, 255);
} else {
  const { ctx, error } = contextOf(dirs, parsed.alias);
  if (error) finish('', error + '\n', 255);
  else if (parsed.op === 'push') {
    const file = readPush(parsed.local);
    if (file.error) finish('', file.error + '\n', 255);
    else {
      const path = pushPath(parsed.path, parsed.local);
      const { answer, markLine } = await call(ctx, 'push', { alias: parsed.alias, path, contentBase64: file.content.toString('base64') });
      const out = outcome(answer);
      finish(out.stdout, out.stderr + markLine, out.exitCode);
    }
  } else {
    const { answer, markLine } = await call(ctx, 'pull', { alias: parsed.alias, path: parsed.path });
    const out = outcome(answer);
    if (answer.status === 'done' && out.exitCode === 0) {
      if (typeof answer.contentBase64 !== 'string') {
        finish(out.stdout, `${out.stderr}${tell('shim.noFileInAnswer')}\n${markLine}`, 255);
      } else {
        const written = writePull(parsed.local, parsed.path, answer.contentBase64);
        if (written.error) finish(out.stdout, `${out.stderr}${written.error}\n${markLine}`, 1);
        else finish(out.stdout, out.stderr + markLine, 0);
      }
    } else {
      finish(out.stdout, out.stderr + markLine, out.exitCode === 0 ? 1 : out.exitCode);
    }
  }
}
