/**
 * For tests: the body of an event stream that knows when the screen took what was sent. What a test sends reaches the screen through
 * reads of its own, so `act` around the sending alone may end before them — on a busy machine the test then looks at the screen of before.
 */
export interface Sender {
  enqueue: (chunk: Uint8Array) => void;
  close: () => void;
}

let last: { asking: boolean; waiting: (() => void)[] } | undefined;

export function testStream(start: (sender: Sender) => void): ReadableStream<Uint8Array> {
  const own: NonNullable<typeof last> = { asking: false, waiting: [] };
  last = own;
  return new ReadableStream<Uint8Array>({
    start(controller) {
      start({
        enqueue: (chunk) => { own.asking = false; controller.enqueue(chunk); },
        close: () => controller.close(),
      });
    },
    // With no room for a chunk ahead (`highWaterMark: 0`) this runs only when the reader, done with every chunk so far, asks for the next.
    pull() {
      own.asking = true;
      own.waiting.splice(0).forEach((done) => done());
    },
  }, { highWaterMark: 0 });
}

/** Inside `act`, after sending: until the reader of the stream opened last has handled all of it. */
export function taken(): Promise<void> {
  const own = last;
  if (own === undefined) throw new Error('no test stream was opened');
  return own.asking ? Promise.resolve() : new Promise((done) => { own.waiting.push(done); });
}
