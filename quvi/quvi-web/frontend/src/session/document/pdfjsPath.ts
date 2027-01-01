import { version } from 'pdfjs-dist/legacy/build/pdf.mjs';

/** pdf.js 가 제 이름으로 받으러 가는 파일들의 자리(vite.config.ts) — 화면과 worker 의 버전이 다르면 열리지 않으므로 버전이 주소에 든다. */
export const PDFJS_PATH = `/vendor/pdfjs-${version}`;
