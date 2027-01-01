#!/usr/bin/env node
// 한글 문서(.hwp)를 고칠 수 있는 .hwpx 로 바꾼다 — 원본은 그대로 둔다.
//   hwp2hwpx <문서.hwp> <결과.hwpx>
// 끝: 0 결과 · 1 문서를 열지 못했다 · 2 인자가 틀렸다. 옮기지 못한 내용이 있으면 표준출력에 적는다.
import { existsSync, readFileSync, writeFileSync } from 'node:fs';

const LIBRARY = process.env.QUVI_RHWP ?? '/opt/rhwp';

const [from, to] = process.argv.slice(2);
if (!from || !to || !/\.hwpx$/i.test(to)) {
  console.error('usage: hwp2hwpx <document.hwp> <result.hwpx>');
  process.exit(2);
}
if (existsSync(to)) {
  console.error(`${to} already exists — name another file`);
  process.exit(2);
}
// 라이브러리가 글자의 폭을 재 달라고 부른다. 배치는 여는 프로그램이 다시 하므로 어림으로 답한다.
globalThis.measureTextWidth = (_font, text) => [...text].reduce((sum, c) => sum + (c.charCodeAt(0) < 0x2000 ? 5 : 10), 0);
const { default: init, HwpDocument } = await import(`${LIBRARY}/rhwp.js`);
await init({ module_or_path: readFileSync(`${LIBRARY}/rhwp_bg.wasm`) });
try {
  const document = new HwpDocument(new Uint8Array(readFileSync(from)));
  const made = document.exportHwpxWithReport();
  writeFileSync(to, made.takeBytes());
  console.log(`${to} written, ${document.pageCount()} pages`);
  const lost = made.contentLoss();
  if (lost && !/^(\[\]|\{\}|null)$/.test(lost)) console.log(`content-loss report: ${lost}`);
} catch (e) {
  console.error(`the document could not be opened or converted: ${e?.message ?? e}`);
  process.exit(1);
}
