import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { expect, test } from 'vitest';
import { WORKSPACE_TOKENS } from './api';

// boundary — the colours this page hands the desktop app's work space are the ones the app's contract names: the app takes
// nothing else, so a token missing here leaves the space unpainted and one renamed there leaves it in its own colours.
// quring-web's build cannot read quvi-desktop, so the list is a copy held to the original here.

const NATIVE = join(__dirname, '../../../../quvi-desktop/contracts/src/native.ts');

test('the work space tokens are quvi-desktop contract\'s WORKSPACE_TOKENS, in its order', () => {
  const source = readFileSync(NATIVE, 'utf8');
  const block = /export const WORKSPACE_TOKENS = \[([\s\S]*?)\] as const;/.exec(source);
  expect(block).not.toBeNull();
  const theirs = [...block![1].matchAll(/"([^"]+)"/g)].map((m) => m[1]);
  expect([...WORKSPACE_TOKENS]).toEqual(theirs);
});

test('the bridge members this page calls are the ones the contract declares on serverSpace', () => {
  const source = readFileSync(NATIVE, 'utf8');
  const member = /serverSpace\?: \{([\s\S]*?)\n {2}\};/.exec(source);
  expect(member).not.toBeNull();
  const names = [...member![1].matchAll(/^\s+(\w+)\(/gm)].map((m) => m[1]);
  expect(names).toEqual(['show', 'hide', 'open', 'style']);
});
