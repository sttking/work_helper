// Command output kept within a limit: the first half and the last half of the limit, with the cut marked. The server
// caps what reaches the conversation again (16 KB, head and tail); the app's limit only keeps a chatty command from
// growing the app's memory without bound. The server reads the size out of this mark (PcCalls), so its words stay as they are.

export class HeadTail {
  private readonly half: number;
  private head: Buffer[] = [];
  private headLen = 0;
  private tail: Buffer = Buffer.alloc(0);
  private total = 0;

  constructor(private readonly limit: number) {
    if (limit < 2) throw new Error("limit too small");
    this.half = Math.floor(limit / 2);
  }

  push(chunk: Buffer | string): void {
    let b = typeof chunk === "string" ? Buffer.from(chunk) : chunk;
    this.total += b.length;
    if (this.headLen < this.half) {
      const take = Math.min(this.half - this.headLen, b.length);
      this.head.push(b.subarray(0, take));
      this.headLen += take;
      b = b.subarray(take);
    }
    if (b.length === 0) return;
    const keep = this.limit - this.half;
    const joined = Buffer.concat([this.tail, b]);
    this.tail = joined.length > keep ? joined.subarray(joined.length - keep) : joined;
  }

  /** The number of bytes received in all. */
  get bytes(): number {
    return this.total;
  }

  get truncated(): boolean {
    return this.total > this.limit;
  }

  toString(): string {
    const head = Buffer.concat(this.head);
    if (!this.truncated) return Buffer.concat([head, this.tail]).toString("utf8");
    const cut = this.total - head.length - this.tail.length;
    return `${head.toString("utf8")}\n…[${cut} bytes cut]…\n${this.tail.toString("utf8")}`;
  }
}
