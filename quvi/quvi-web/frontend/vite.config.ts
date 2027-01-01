/// <reference types="vitest/config" />
import react from '@vitejs/plugin-react';
import { cpSync, mkdirSync, readFileSync, statSync, writeFileSync } from 'node:fs';
import { availableParallelism } from 'node:os';
import { extname, join, normalize, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { gzipSync } from 'node:zlib';
import { defineConfig, type Plugin } from 'vite';

// web_quvi 에서 가져온 아이콘·글꼴·로고·답 그리기 파일과 라이브러리 — 그 자리의 배치 그대로 src/vendor 에 복사해 둔다(src/vendor/README.md).
const vendor = fileURLToPath(new URL('./src/vendor', import.meta.url));

// 앱과 Canvas 의 초안이 함께 쓰는 제품 파일 — 저장이 앱에 넣는 것과 같은 파일을 Canvas 가 초안에 심는다.
const kit = fileURLToPath(new URL('../../apps/_kit', import.meta.url));

// 서버가 앱에 심는 읽기 스크립트 — 카드 안의 화면에는 콘솔이 같은 파일을 심는다.
const reader = fileURLToPath(new URL('../src/main/resources/apps-reader', import.meta.url));

// Monaco 의 AMD loader 는 `vs/` 아래 파일을 제 이름으로 받으러 가므로 해시 붙은 파일 하나로 낼 수 없다 — 개발 서버는 그 디렉토리를
// 그대로 내주고, 빌드는 dist 의 같은 자리에 복사한다(`src/libs.ts` 의 MONACO_VS).
const monacoVs = join(vendor, 'shared-js/vendor/monaco-editor/min/vs');
const MONACO_PATH = '/vendor/monaco-editor/vs';
const TYPES: Record<string, string> = { '.js': 'text/javascript', '.css': 'text/css', '.ttf': 'font/ttf' };

// pdf.js 도 worker·글자표·글꼴을 제 이름으로 받으러 간다 — 같은 길로 낸다(`src/session/document/pdfjsPath.ts`).
const pdfjs = fileURLToPath(new URL('./node_modules/pdfjs-dist', import.meta.url));
const PDFJS_PATH = `/vendor/pdfjs-${(JSON.parse(readFileSync(join(pdfjs, 'package.json'), 'utf8')) as { version: string }).version}`;

function pdfjsDirectory(): Plugin {
  // worker 는 .js 로 낸다 — .mjs 를 스크립트로 내주지 않는 앞단(nginx 의 mime.types)에서는 module 이 거절된다.
  const from = (path: string) => (path === '/pdf.worker.min.js' ? join(pdfjs, 'legacy/build/pdf.worker.min.mjs')
    : path === '/LICENSE' ? join(pdfjs, 'LICENSE') : /^\/(cmaps|standard_fonts|wasm)\//.test(path) ? join(pdfjs, path) : null);
  let outDir = 'dist';
  return {
    name: 'quring-pdfjs-directory',
    configResolved(config) {
      outDir = resolve(config.root, config.build.outDir);
    },
    configureServer(server) {
      server.middlewares.use(PDFJS_PATH, (req, res, next) => {
        const file = from(normalize(decodeURIComponent((req.url ?? '/').split('?')[0])));
        if (file === null || !statSync(file, { throwIfNoEntry: false })?.isFile()) return next();
        res.setHeader('Content-Type', TYPES[extname(file).replace('.mjs', '.js')] ?? 'application/octet-stream');
        res.end(readFileSync(file));
      });
    },
    writeBundle() {
      const to = join(outDir, PDFJS_PATH);
      for (const file of ['/pdf.worker.min.js', '/LICENSE']) cpSync(from(file) as string, join(to, file));
      for (const dir of ['cmaps', 'standard_fonts', 'wasm']) {
        // wasm 은 콘솔의 CSP 가 돌리지 않아 대신 쓰는 .js 만 나른다. 문서의 스크립트를 돌리는 quickjs 는 쓰지 않는다. Liberation 글꼴은
        // GPL 이라 고객사에 싣지 않는다 — 그 자리(Helvetica·Arial)는 보는 PC 의 글꼴이 맡는다.
        cpSync(join(pdfjs, dir), join(to, dir), { recursive: true, filter: (path) => !/\.wasm$|quickjs|liberation/i.test(path) });
      }
    },
  };
}

// 한글 문서를 여는 rhwp — wasm 은 화면이 받아 worker 에 넘긴다(worker 는 네트워크에 닿지 못한다). 압축을 켜지 않은 앞단에서도 작게
// 받도록 눌러서 낸다.
const rhwp = fileURLToPath(new URL('./node_modules/@rhwp/core', import.meta.url));
const RHWP_VERSION = (JSON.parse(readFileSync(join(rhwp, 'package.json'), 'utf8')) as { version: string }).version;
const RHWP_PATH = `/vendor/rhwp-${RHWP_VERSION}`;

function rhwpDirectory(): Plugin {
  const wasm = () => gzipSync(readFileSync(join(rhwp, 'rhwp_bg.wasm')), { level: 9 });
  let outDir = 'dist';
  return {
    name: 'quring-rhwp-directory',
    configResolved(config) {
      outDir = resolve(config.root, config.build.outDir);
    },
    configureServer(server) {
      let pressed: Buffer | undefined;
      server.middlewares.use(`${RHWP_PATH}/rhwp.wasm.gz`, (_req, res) => {
        res.setHeader('Content-Type', 'application/octet-stream');
        res.end(pressed ??= wasm());
      });
    },
    writeBundle() {
      const to = join(outDir, RHWP_PATH);
      mkdirSync(to, { recursive: true });
      writeFileSync(join(to, 'rhwp.wasm.gz'), wasm());
      cpSync(join(rhwp, 'LICENSE'), join(to, 'LICENSE'));
      cpSync(join(vendor, 'rhwp/THIRD_PARTY_LICENSES.md'), join(to, 'THIRD_PARTY_LICENSES.md'));
    },
  };
}

// HEIC 을 펴는 libheif(LGPL) — 라이선스 전문을 함께 낸다. 라이브러리는 `heic.worker` 의 파일 하나에만 든다.
function libheifLicense(): Plugin {
  const from = fileURLToPath(new URL('./node_modules/libheif-js', import.meta.url));
  const { version } = JSON.parse(readFileSync(join(from, 'package.json'), 'utf8')) as { version: string };
  let outDir = 'dist';
  return {
    name: 'quring-libheif-license',
    configResolved(config) {
      outDir = resolve(config.root, config.build.outDir);
    },
    writeBundle() {
      const to = join(outDir, `/vendor/libheif-${version}`);
      mkdirSync(to, { recursive: true });
      cpSync(join(from, 'libheif-wasm/LICENSE'), join(to, 'LICENSE'));
    },
  };
}

/** 라이브러리가 제 옆에서 wasm 을 찾는 줄을 지운다 — 남겨 두면 누르지 않은 wasm 이 번들에 한 벌 더 실린다. */
function rhwpWithoutItsWasm(): Plugin {
  return {
    name: 'quring-rhwp-without-its-wasm',
    transform(code, id) {
      if (!/@rhwp\/core\/rhwp\.js/.test(id)) return null;
      const cut = code.replace("new URL('rhwp_bg.wasm', import.meta.url)", 'undefined');
      if (cut === code) throw new Error('@rhwp/core no longer looks for its wasm the way this build removes');
      return { code: cut, map: null };
    },
  };
}

// 화이트보드(Excalidraw)는 글꼴을 제 이름으로 받으러 간다(`src/session/document/whiteboardAssets.ts`). Liberation 은 pdf.js 의 그것과 같은
// 까닭으로 싣지 않는다 — 그 글꼴을 고른 글은 보는 PC 의 글꼴로 선다.
const excalidraw = fileURLToPath(new URL('./node_modules/@excalidraw/excalidraw', import.meta.url));
const EXCALIDRAW_VERSION = (JSON.parse(readFileSync(join(excalidraw, 'package.json'), 'utf8')) as { version: string }).version;
const EXCALIDRAW_PATH = `/vendor/excalidraw-${EXCALIDRAW_VERSION}`;

function excalidrawDirectory(): Plugin {
  const fonts = join(excalidraw, 'dist/prod/fonts');
  let outDir = 'dist';
  return {
    name: 'quring-excalidraw-directory',
    configResolved(config) {
      outDir = resolve(config.root, config.build.outDir);
    },
    configureServer(server) {
      server.middlewares.use(`${EXCALIDRAW_PATH}/fonts`, (req, res, next) => {
        const file = join(fonts, normalize(decodeURIComponent((req.url ?? '/').split('?')[0])));
        if (!file.startsWith(fonts) || !statSync(file, { throwIfNoEntry: false })?.isFile()) return next();
        res.setHeader('Content-Type', 'font/woff2');
        res.end(readFileSync(file));
      });
    },
    // 우리 서버에 없는 글꼴을 바깥 CDN 에서 받는 길을 지운다 — 같은 자리를 다시 가리키게 한다.
    transform(code, id) {
      if (!/@excalidraw\/excalidraw\/dist\/prod\//.test(id) || !code.includes('esm.sh')) return null;
      const cut = code.replace(/`https:\/\/esm\.sh\/\$\{.{1,120}?\}\/dist\/prod\/`/, `location.origin+${JSON.stringify(`${EXCALIDRAW_PATH}/`)}`);
      if (cut.includes('esm.sh')) throw new Error('@excalidraw/excalidraw no longer names its font CDN the way this build removes');
      return { code: cut, map: null };
    },
    writeBundle() {
      const to = join(outDir, EXCALIDRAW_PATH);
      cpSync(fonts, join(to, 'fonts'), { recursive: true, filter: (path) => !/liberation/i.test(path) });
      cpSync(join(vendor, 'excalidraw/THIRD_PARTY_LICENSES.md'), join(to, 'THIRD_PARTY_LICENSES.md'));
    },
  };
}

function monacoDirectory(): Plugin {
  let outDir = 'dist';
  return {
    name: 'quvi-monaco-directory',
    configResolved(config) {
      outDir = resolve(config.root, config.build.outDir);
    },
    configureServer(server) {
      server.middlewares.use(MONACO_PATH, (req, res, next) => {
        const file = join(monacoVs, normalize(decodeURIComponent((req.url ?? '/').split('?')[0])));
        if (!file.startsWith(monacoVs) || !statSync(file, { throwIfNoEntry: false })?.isFile()) return next();
        res.setHeader('Content-Type', TYPES[extname(file)] ?? 'application/octet-stream');
        res.end(readFileSync(file));
      });
    },
    writeBundle() {
      cpSync(monacoVs, join(outDir, MONACO_PATH), { recursive: true });
    },
  };
}

/**
 * How many test files run at once where the container may use fewer cores than the machine has; undefined where nothing limits it.
 * Node counts the machine's: 31 workers took turns on one core, and a screen that takes a second alone ran past the time limit.
 */
function workersWithinQuota(): number | undefined {
  try {
    const [quota, period] = readFileSync('/sys/fs/cgroup/cpu.max', 'utf8').trim().split(' ').map(Number);
    // One more than the cores: a test also waits. Never more than vitest would start by itself.
    return quota > 0 ? Math.min(Math.ceil(quota / period) + 1, Math.max(1, availableParallelism() - 1)) : undefined;
  } catch {
    return undefined;
  }
}

// 개발 서버는 앱(기본 8030)의 헬스 경로와 agent(기본 8020)의 /api 를 그대로 넘겨 받는다 — 화면 코드는 운영과 같은 상대 경로를 쓴다.
export default defineConfig({
  plugins: [react(), monacoDirectory(), pdfjsDirectory(), rhwpDirectory(), libheifLicense(), excalidrawDirectory()],
  define: { __RHWP_VERSION__: JSON.stringify(RHWP_VERSION), __EXCALIDRAW_VERSION__: JSON.stringify(EXCALIDRAW_VERSION) },
  optimizeDeps: { exclude: ['@rhwp/core'] },
  worker: {
    plugins: () => [rhwpWithoutItsWasm()],
    // 이 자리의 응답에는 서버가 가두는 정책을 싣는다(quring-web 의 ConfinedWorkers) — 자리를 옮기면 함께 옮긴다.
    rollupOptions: { output: { entryFileNames: 'workers/[name]-[hash].js' } },
  },
  resolve: {
    alias: { '@vendor': vendor, '@kit': kit, '@reader': reader },
  },
  server: {
    fs: { allow: ['.', kit, reader] },
    proxy: {
      '/health': process.env.QUVI_WEB_URL ?? 'http://localhost:8030',
      '/api': process.env.QUVI_AGENT_URL ?? 'http://localhost:8020',
    },
  },
  build: {
    outDir: 'dist',
    emptyOutDir: true,
  },
  test: {
    environment: 'jsdom',
    setupFiles: ['./src/test-setup.ts'],
    // The image build runs this suite beside other builds, where a screen that takes a second alone passes vitest's 5 s.
    testTimeout: 20_000,
    maxWorkers: workersWithinQuota(),
  },
});
