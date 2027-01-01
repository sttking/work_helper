// Whether Claude Code has a whole record of a session: `projects/<working directory>/<session id>.jsonl` in its configuration
// directory. It writes the file at the session's first message, not when the session opens.

import { readdirSync, readFileSync, rmSync, statSync } from 'node:fs';
import { homedir } from 'node:os';
import { join } from 'node:path';

// Records walked and found whole. Only this process's Claude writes them from then on, so they are not read again.
const whole = new Set<string>();

/**
 * False only when the place was read and no whole record of that id is in it: a record taken for missing costs the conversation its
 * context. A cut one is removed, since Claude opens no new session under an id that has a file.
 */
export function hasRecord(env: NodeJS.ProcessEnv, sessionId: string): boolean {
  const projects = join(env.CLAUDE_CONFIG_DIR || join(env.HOME || homedir(), '.claude'), 'projects');
  try {
    const files = readdirSync(projects)
      .map((cwd) => join(projects, cwd, `${sessionId}.jsonl`))
      .filter((file) => statSync(file, { throwIfNoEntry: false })?.isFile());
    return files.filter((file) => {
      if (whole.has(file)) return true;
      if (isCut(readFileSync(file, 'utf8'))) {
        rmSync(file);
        return false;
      }
      whole.add(file);
      return true;
    }).length > 0;
  } catch (e) {
    return (e as NodeJS.ErrnoException).code !== 'ENOENT';
  }
}

/**
 * Whether the record's beginning is gone: its first message follows one that is not in it. A parent missing further on is no cut —
 * Claude goes on from the message before it, and whole records have such gaps after a compaction (2.1.354, seen by running it).
 */
function isCut(record: string): boolean {
  for (const line of record.split('\n')) {
    let entry: any;
    try {
      entry = JSON.parse(line);
    } catch {
      continue;
    }
    if (typeof entry?.uuid !== 'string' || entry.isSidechain) continue;
    return typeof entry.parentUuid === 'string' && !record.includes(`"uuid":"${entry.parentUuid}"`);
  }
  return false;
}
