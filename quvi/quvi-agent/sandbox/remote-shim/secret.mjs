#!/usr/bin/node --no-warnings
// `secret <NAME> --about '<text>' [--starts-with <prefix>]` — asks the conversation's maker to put a value into the
// conversation's secret slot NAME in their desktop app's own window (RD-C3), as one PC call quring makes like `ssh`'s. The
// value stays in that app on the person's PC: this command learns only that it is in, its length and whether it starts with
// the prefix. A command then uses it with `ssh --secret NAME <alias> '… $NAME …'`.
//
// The interpreter is named — see `ssh.mjs`.

import { call, currentDirs, finish, noDirsText, outcome, parseSecretArgs, secretAskingLine, tell } from './remote.mjs';

const ctx = await currentDirs(process.env);
const parsed = parseSecretArgs(process.argv.slice(2));
if (parsed.error) finish('', `${parsed.error}\n`, 255);
else if (!ctx) finish('', `${noDirsText()}\n${tell('shim.secretNeedsServer')}\n`, 255);
else {
  const body = { name: parsed.name, about: parsed.about, ...(parsed.startsWith ? { startsWith: parsed.startsWith } : {}) };
  const { answer, markLine } = await call(ctx, 'secret', body, { asking: () => secretAskingLine(parsed.name) });
  const out = outcome(answer);
  finish(out.stdout, out.stderr + markLine, out.exitCode);
}
