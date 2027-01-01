// The server's end of a WebSocket. Playwright's own stand-in runs its messages in the page, where that counts as a press.
import { createHash } from 'node:crypto';

const TEXT = 1;
const BINARY = 2;
const CLOSE = 8;

/** For the 'upgrade' of a node:http server. `onMessage` gives text as a string and anything else as a Buffer. */
export function socketOf(req, socket) {
  const accept = createHash('sha1').update(`${req.headers['sec-websocket-key']}258EAFA5-E914-47DA-95CA-C5AB0DC85B11`).digest('base64');
  const protocol = req.headers['sec-websocket-protocol']?.split(',')[0].trim();
  socket.write(`HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: ${accept}\r\n${protocol ? `Sec-WebSocket-Protocol: ${protocol}\r\n` : ''}\r\n`);
  let read = Buffer.alloc(0);
  let told = () => undefined;
  let parts = [];
  let kind = TEXT;
  const frame = () => {
    if (read.length < 2) return false;
    const short = read[1] & 127;
    const head = short === 126 ? 4 : short === 127 ? 10 : 2;
    if (read.length < head + 4) return false;
    const size = short === 126 ? read.readUInt16BE(2) : short === 127 ? Number(read.readBigUInt64BE(2)) : short;
    if (read.length < head + 4 + size) return false;
    const mask = read.subarray(head, head + 4);
    const body = Buffer.from(read.subarray(head + 4, head + 4 + size)).map((byte, i) => byte ^ mask[i % 4]);
    const [op, isLast] = [read[0] & 15, read[0] >> 7 === 1];
    read = read.subarray(head + 4 + size);
    if (op === CLOSE) socket.end();
    if (op > BINARY) return true;
    if (op !== 0) kind = op;
    parts.push(body);
    if (isLast) {
      const whole = Buffer.concat(parts);
      parts = [];
      told(kind === TEXT ? whole.toString() : whole);
    }
    return true;
  };
  socket.on('data', (more) => { read = Buffer.concat([read, more]); while (frame()); });
  socket.on('error', () => socket.destroy());
  return {
    onMessage: (listener) => { told = listener; },
    send(data) {
      if (socket.destroyed) return;
      const body = Buffer.from(data);
      const head = body.length < 126 ? Buffer.from([0, body.length]) : body.length < 65_536 ? Buffer.alloc(4) : Buffer.alloc(10);
      if (head.length === 4) { head[1] = 126; head.writeUInt16BE(body.length, 2); }
      if (head.length === 10) { head[1] = 127; head.writeBigUInt64BE(BigInt(body.length), 2); }
      head[0] = 128 | (typeof data === 'string' ? TEXT : BINARY);
      socket.write(Buffer.concat([head, body]));
    },
  };
}
