// The real Claude CLI as the tests start it. Closing a session only ends the CLI's input: the CLI then saves its settings
// and its record of the conversation, and leaves by itself about half a second later. A directory it uses can be removed
// only after that, however often the removal is tried again.

import { spawn } from 'node:child_process';
import { query } from '@anthropic-ai/claude-agent-sdk';

export interface ClaudeCli {
  /** The SDK's `query`. */
  query: typeof query;
  /** Settles once every CLI this has started is gone. Close their sessions first: the SDK kills one that does not leave. */
  gone(): Promise<void>;
}

export function claudeCli(): ClaudeCli {
  const ends: Promise<void>[] = [];
  return {
    query: ({ prompt, options }) =>
      query({
        prompt,
        options: {
          ...options,
          spawnClaudeCodeProcess: ({ command, args, cwd, env, signal }) => {
            const cli = spawn(command, args, { cwd, env, signal, stdio: ['pipe', 'pipe', 'inherit'] });
            ends.push(new Promise((resolve) => {
              cli.once('exit', () => resolve());
              cli.once('error', () => cli.pid === undefined && resolve());
            }));
            return cli;
          },
        },
      }),
    gone: async () => void (await Promise.all(ends)),
  };
}
