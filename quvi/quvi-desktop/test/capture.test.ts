import { describe, expect, it } from "vitest";
import { HeadTail } from "../src/core/capture";

describe("HeadTail", () => {
  it("keeps everything under the limit", () => {
    const c = new HeadTail(10);
    c.push("abc");
    c.push(Buffer.from("defg"));
    expect(c.truncated).toBe(false);
    expect(c.toString()).toBe("abcdefg");
  });
  it("keeps head and tail and marks the cut", () => {
    const c = new HeadTail(10);
    for (const ch of "0123456789abcdefghij") c.push(ch);
    expect(c.bytes).toBe(20);
    expect(c.truncated).toBe(true);
    expect(c.toString()).toBe("01234\n…[10 bytes cut]…\nfghij");
  });
  it("handles one large chunk the same as many small ones", () => {
    const c = new HeadTail(8);
    c.push("x".repeat(3) + "y".repeat(100) + "z".repeat(4));
    expect(c.toString()).toBe("xxxy\n…[99 bytes cut]…\nzzzz");
  });
  it("is exact at the limit", () => {
    const c = new HeadTail(6);
    c.push("abcdef");
    expect(c.toString()).toBe("abcdef");
  });
});
