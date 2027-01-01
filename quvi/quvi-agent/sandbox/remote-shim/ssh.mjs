#!/usr/bin/node --no-warnings
// `ssh <alias> <command…>` — a command in one of the conversation's 원격 서버, as one PC call quring makes and the
// maker's desktop app runs (RD-C2). Not OpenSSH: no interactive shell, no forwarding, no stdin to the command.
// `--secret NAME` gives the command a secret slot as `$NAME` on the server (RD-I23) — the value never comes here.
//
// The interpreter is named, with its warnings off: the image's node may still call `fetch` experimental, and a warning on
// stderr would be read as the command's own.

import { aliasList, call, contextOf, currentDirs, finish, noDirsText, outcome, parseSshArgs, sshUsage, tell } from './remote.mjs';

async function readStdin() {
  const chunks = [];
  for await (const chunk of process.stdin) chunks.push(chunk);
  return Buffer.concat(chunks).toString('utf8');
}

const dirs = await currentDirs(process.env);
const parsed = parseSshArgs(process.argv.slice(2));
if (parsed.error) {
  finish('', `${parsed.error}\n${parsed.usage ? (dirs ? aliasList(dirs.dirs) : noDirsText()) + '\n' : ''}`, 255);
} else {
  const { ctx, error } = contextOf(dirs, parsed.alias);
  if (error) finish('', error + '\n', 255);
  else {
    let command = parsed.command;
    if (command == null) {
      if (process.stdin.isTTY) {
        finish('', `${tell('shim.noShell', { alias: parsed.alias })}\n`, 255);
      } else {
        command = (await readStdin()).trim();
        if (command === '') finish('', `${tell('shim.noCommand')}\n${sshUsage()}\n`, 255);
      }
    }
    if (command) {
      const body = { alias: parsed.alias, command, ...(parsed.secrets ? { secrets: parsed.secrets } : {}) };
      const { answer, markLine } = await call(ctx, 'exec', body);
      const out = outcome(answer);
      finish(out.stdout, out.stderr + markLine, out.exitCode);
    }
  }
}
