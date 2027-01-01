// The server says over the link that a call is waiting. A notice that does not arrive — lost on a connection that only
// looks open — would leave the call to expire unseen, so the waiting calls are also read on a clock while linked.

export const PENDING_EVERY_MS = 30_000;

/** Reads the waiting calls every {@link PENDING_EVERY_MS} while the link is ready. */
export function watchPending(linked: () => boolean, poll: () => unknown): NodeJS.Timeout {
  const timer = setInterval(() => {
    if (linked()) void poll();
  }, PENDING_EVERY_MS);
  timer.unref();
  return timer;
}
