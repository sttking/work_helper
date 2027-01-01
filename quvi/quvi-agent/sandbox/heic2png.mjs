#!/usr/bin/env node
// 아이폰의 사진(.heic·.heif)을 다른 도구가 읽는 .png 로 바꾼다 — 원본은 그대로 둔다.
//   heic2png <사진.heic> <결과.png> [긴 변의 화소]
// 끝: 0 결과 · 1 사진을 열지 못했다 · 2 인자가 틀렸다. 긴 변을 주면 정수 배로만 줄여 그 길이를 넘지 않는다.
import { readFileSync, writeFileSync } from 'node:fs';
import * as zlib from 'node:zlib';

const LIBRARY = process.env.QUVI_LIBHEIF ?? '/opt/libheif';

const [from, to, side] = process.argv.slice(2);
if (!from || !to || !/\.png$/i.test(to) || (side !== undefined && !(Number(side) > 0))) {
  console.error('usage: heic2png <picture.heic> <result.png> [longest side in pixels]');
  process.exit(2);
}

// Node 18 의 zlib 에는 crc32 가 없다.
const TABLE = Uint32Array.from({ length: 256 }, (_, n) => {
  for (let k = 0; k < 8; k++) n = n & 1 ? 0xedb88320 ^ (n >>> 1) : n >>> 1;
  return n >>> 0;
});
const crc32 = zlib.crc32 ?? ((bytes) => {
  let c = 0xffffffff;
  for (const b of bytes) c = TABLE[(c ^ b) & 0xff] ^ (c >>> 8);
  return (c ^ 0xffffffff) >>> 0;
});

function chunk(kind, data) {
  const out = Buffer.alloc(12 + data.length);
  out.writeUInt32BE(data.length, 0);
  out.write(kind, 4, 'latin1');
  data.copy(out, 8);
  out.writeUInt32BE(crc32(out.subarray(4, 8 + data.length)), 8 + data.length);
  return out;
}

/** 화소 `by`×`by` 개의 평균 하나로 줄인 RGB 의 PNG. */
function png(rgba, width, height, by) {
  const w = Math.floor(width / by);
  const h = Math.floor(height / by);
  const rows = Buffer.alloc((w * 3 + 1) * h);
  let at = 0;
  for (let y = 0; y < h; y++) {
    rows[at++] = 0;
    for (let x = 0; x < w; x++) {
      for (let c = 0; c < 3; c++) {
        let sum = 0;
        for (let v = 0; v < by; v++) for (let u = 0; u < by; u++) sum += rgba[((y * by + v) * width + x * by + u) * 4 + c];
        rows[at++] = Math.round(sum / (by * by));
      }
    }
  }
  const head = Buffer.alloc(13);
  head.writeUInt32BE(w, 0);
  head.writeUInt32BE(h, 4);
  head.set([8, 2, 0, 0, 0], 8);
  return { w, h, bytes: Buffer.concat([Buffer.from('\x89PNG\r\n\x1a\n', 'latin1'), chunk('IHDR', head), chunk('IDAT', zlib.deflateSync(rows, { level: 6 })), chunk('IEND', Buffer.alloc(0))]) };
}

try {
  const { default: libheif } = await import(`${LIBRARY}/libheif-wasm/libheif-bundle.mjs`);
  const images = new (await libheif()).HeifDecoder().decode(readFileSync(from));
  const image = images.find((i) => i.is_primary()) ?? images[0];
  if (image === undefined) throw new Error('not a HEIC picture, or a broken one');
  const width = image.get_width();
  const height = image.get_height();
  const out = await new Promise((resolve) => image.display({ data: new Uint8ClampedArray(width * height * 4), width, height }, resolve));
  if (out === null) throw new Error('the picture could not be decoded');
  const by = side === undefined ? 1 : Math.max(1, Math.ceil(Math.max(width, height) / Number(side)));
  const made = png(out.data, width, height, by);
  writeFileSync(to, made.bytes);
  console.log(`${to} written, ${made.w}x${made.h}${by > 1 ? ` (the original is ${width}x${height})` : ''}${images.length > 1 ? `, 1 of ${images.length} pictures in the file` : ''}`);
} catch (e) {
  console.error(`heic2png: ${from}: ${e?.message ?? e}`);
  process.exit(1);
}
