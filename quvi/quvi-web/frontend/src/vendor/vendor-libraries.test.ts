import { existsSync, readdirSync, readFileSync, statSync } from 'node:fs';
import { join, relative } from 'node:path';
import { expect, test } from 'vitest';

// Purpose: invariant — vendor·libs 폴더에 파일로 실은 서드파티 라이브러리·글꼴은 모두 vendor-libraries.json 에 이름·버전·라이선스와 함께
// 있다. manifest 없는 minify 본이라 도구가 이미지에서 찾지 못하고, 고객에게 주는 고지(NOTICE)는 이 목록과 같이 고친다.

const VENDOR = __dirname;
/** 그 폴더 안에 있지만 우리가 쓴 파일. */
const FIRST_PARTY = new Set(['css/libs/flatpickr/flatpickr-theme.css']);

type Library = { name: string; version: string; license: string; purl: string; url: string; paths: string[] };
const libraries: Library[] = JSON.parse(readFileSync(join(VENDOR, 'vendor-libraries.json'), 'utf8'));
const listed = libraries.flatMap((l) => l.paths);

function files(dir: string): string[] {
  return readdirSync(dir).flatMap((n) => {
    const f = join(dir, n);
    return statSync(f).isDirectory() ? files(f) : [f];
  });
}

test('every library in the list has its name, version, license and address', () => {
  for (const l of libraries) {
    for (const field of ['name', 'version', 'license', 'purl', 'url'] as const) expect(l[field], `${l.name} ${field}`).toBeTruthy();
  }
});

test('every third-party file under a vendor or libs folder is in the list, and every listed path exists', () => {
  const unlisted = files(VENDOR)
    .map((f) => relative(VENDOR, f).replaceAll('\\', '/'))
    .filter((f) => /\/(vendor|libs)\//.test(f) && !FIRST_PARTY.has(f))
    // a listed path ending in '/' covers everything under it
    .filter((f) => !listed.some((p) => (p.endsWith('/') ? f.startsWith(p) : f === p)));
  expect(unlisted).toEqual([]);
  expect(listed.filter((p) => !existsSync(join(VENDOR, p)))).toEqual([]);
});
