import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { PENDING_EVERY_MS, watchPending } from "../src/main/relay/pendingWatch";

beforeEach(() => vi.useFakeTimers());
afterEach(() => vi.useRealTimers());

describe("reading the waiting calls on a clock", () => {
  it("reads them again with no notice from the server, and only while linked", () => {
    let linked = true;
    const poll = vi.fn();
    const timer = watchPending(() => linked, poll);

    vi.advanceTimersByTime(PENDING_EVERY_MS * 2);
    expect(poll).toHaveBeenCalledTimes(2);

    linked = false;
    vi.advanceTimersByTime(PENDING_EVERY_MS * 2);
    expect(poll).toHaveBeenCalledTimes(2);
    clearInterval(timer);
  });
});
