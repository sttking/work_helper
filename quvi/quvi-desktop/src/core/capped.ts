// Bytes read up to a bound: a pushed file from quring (`GET /relay/:id/content`) or a pulled one from a server is read
// whole, and refused the moment it passes the bound — never buffered past it.
import { say } from "./i18n";

export class TooLarge extends Error {
  constructor(readonly max: number) {
    super(say("files.tooBig", { max }));
  }
}

/** Every chunk of `source` joined, throwing {@link TooLarge} as soon as more than `max` bytes came. */
export async function readCapped(source: AsyncIterable<Uint8Array>, max: number): Promise<Buffer> {
  const parts: Buffer[] = [];
  let total = 0;
  for await (const chunk of source) {
    total += chunk.byteLength;
    if (total > max) throw new TooLarge(max);
    parts.push(Buffer.from(chunk.buffer, chunk.byteOffset, chunk.byteLength));
  }
  return Buffer.concat(parts, total);
}
