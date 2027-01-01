// A stand-in for the SDK's `query`: it yields what a script says, one message at a time, and records what the session asked
// of it. Tests drive it by `push`; nothing here knows Claude.

import type { QueryFn, QueryHandle } from '../../src/session.js';

export interface Permission {
  behavior: string;
  updatedInput?: Record<string, unknown>;
  message?: string;
}

export class FakeClaude {
  readonly opened: { options: Record<string, any>; userMessages: any[] }[] = [];
  readonly permissions: Permission[] = [];
  readonly mcpUpdates: Record<string, unknown>[] = [];
  readonly models: string[] = [];
  /** The messages asked to be taken out of the queue, and what the fake answers — a function to hold the answer back. */
  readonly cancels: string[] = [];
  cancel: (uuid: string) => boolean | Promise<boolean> = () => true;
  interrupts = 0;
  /** The calls asked to be moved to the background, and what the fake answers. */
  readonly moves: string[] = [];
  move: (toolUseId: string) => boolean = () => true;
  /** The tasks asked to be ended; a function of a test's says what comes of it. */
  readonly stops: string[] = [];
  stop: (taskId: string) => void | Promise<void> = () => undefined;
  closed = 0;
  /** Makes the next stream throw after it yields what is queued. */
  failWith: string | null = null;
  /** While set, the relay connection is not answered until the promise settles — a slow relay, or one that fails. */
  relay: Promise<void> | null = null;

  /** While set, an interrupt is not answered until the promise settles — a Claude that hangs. */
  interrupted: Promise<void> | null = null;

  private queue: { item: any; done: () => void }[] = [];
  private wake: (() => void) | null = null;
  private current: (() => void) | null = null;

  /** Queues a message; the promise settles once the session has taken it and asked for the next. */
  push(item: any): Promise<void> {
    return new Promise((done) => {
      this.queue.push({ item, done });
      this.wake?.();
      this.wake = null;
    });
  }

  get last() {
    return this.opened[this.opened.length - 1];
  }

  readonly query: QueryFn = ({ prompt, options }) => {
    const record = { options: options as Record<string, any>, userMessages: [] as any[] };
    this.opened.push(record);
    void (async () => {
      for await (const m of prompt) record.userMessages.push(m);
    })();
    const self = this;
    // A closed handle's stream ends, as the SDK's does: it takes nothing that was meant for the one that replaced it.
    let shut = false;
    const handle: QueryHandle = {
      [Symbol.asyncIterator]() {
        return {
          async next() {
            self.current?.();
            self.current = null;
            for (;;) {
              if (shut) return { value: undefined, done: true };
              const next = self.queue.shift();
              if (next) {
                self.current = next.done;
                if (next.item.ask) {
                  // Claude goes on speaking while a permission waits.
                  void (options as any)
                    .canUseTool(next.item.ask.tool ?? 'AskUserQuestion', next.item.ask.input, {
                      ...next.item.ask.why,
                      toolUseID: next.item.ask.toolUseID,
                      signal: new AbortController().signal,
                    })
                    .then((permission: Permission) => self.permissions.push(permission));
                  continue;
                }
                return { value: next.item, done: false };
              }
              if (self.failWith != null) {
                const message = self.failWith;
                self.failWith = null;
                throw new Error(message);
              }
              await new Promise<void>((r) => (self.wake = r));
            }
          },
        };
      },
      async interrupt() {
        self.interrupts += 1;
        if (self.interrupted != null) await self.interrupted;
      },
      close() {
        shut = true;
        self.wake?.();
        self.wake = null;
        self.closed += 1;
      },
      async setMcpServers(servers) {
        self.mcpUpdates.push(servers);
        if (self.relay != null) await self.relay;
      },
      async setModel(model) {
        self.models.push(model);
      },
      async backgroundTasks(toolUseId) {
        self.moves.push(toolUseId);
        return self.move(toolUseId);
      },
      async stopTask(taskId) {
        self.stops.push(taskId);
        await self.stop(taskId);
      },
      async cancelAsyncMessage(uuid) {
        self.cancels.push(uuid);
        return self.cancel(uuid);
      },
    };
    return handle;
  };
}
