import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join } from 'node:path';
import { afterEach, expect, test } from 'vitest';
import en from './en.json';
import ko from './ko.json';
import { catalogs, currentLang, t } from './index';

const SRC = join(__dirname, '..');

afterEach(() => {
  document.documentElement.lang = '';
});

const sentences = (catalog: object) =>
  Object.fromEntries(Object.entries(catalog).filter(([k]) => !k.startsWith('$'))) as Record<string, string>;
const keysOf = (catalog: object) => Object.keys(sentences(catalog)).sort();

// A language one of them does not know would be offered and then not spoken, or reload the page for ever.
test('every list of screen languages in the product is the same', () => {
  const files = (dir: string) => readdirSync(join(process.cwd(), dir)).filter((f) => f.endsWith('.json')).map((f) => f.replace('.json', '')).sort();
  const known = Object.keys(catalogs).sort();
  expect(files('src/i18n')).toEqual(known);
  expect(files('../../quvi-agent/src/main/resources/words')).toEqual(known);
  const firstPaint = readFileSync(join(process.cwd(), '../src/main/java/com/daquv/quviweb/apps/FirstPaintFilter.java'), 'utf8');
  expect([.../LANGUAGES = Set\.of\(([^)]*)\)/.exec(firstPaint)![1].matchAll(/"(\w+)"/g)].map((m) => m[1]).sort()).toEqual(known);
});

test('both languages carry the same key set', () => {
  expect(keysOf(ko)).toEqual(keysOf(en));
});

test('both languages fill the same placeholders in every sentence', () => {
  // The product's name may stand a different number of times; it must stand in both or in neither.
  const PRODUCT = /\{product(?:Id)?(?:\|[^}]*)?\}/g;
  const holes = (s: string) => [...s.replace(PRODUCT, '').matchAll(/\{(\w+)\}/g)].map((m) => m[1]).sort().concat(s.search(PRODUCT) >= 0 ? 'product' : []);
  // 문장마다 expect 를 부르면 2천 건에 2.7초라 CI 의 병렬 부하에서 5초를 넘는다 — 어긋난 키만 모아 한 번에 본다.
  const koSentences = sentences(ko);
  const mismatched = Object.entries(sentences(en))
    .filter(([key, sentence]) => holes(koSentences[key]).join() !== holes(sentence).join())
    .map(([key]) => key);
  expect(mismatched).toEqual([]);
});

test('no sentence calls the chat with the agent by its earlier names', () => {
  const earlier = /기본 (?:채팅|세션)|메인 (?:채팅|대화|세션)|(?:default|main) chat/i;
  const offenders = [ko, en].flatMap((catalog) => Object.entries(sentences(catalog)).filter(([, sentence]) => earlier.test(sentence)).map(([key]) => key));
  expect(offenders).toEqual([]);
});

test('the sentence follows the language baked into <html lang>, English when there is none', () => {
  expect(t('tool.done')).toBe(en['tool.done']);
  document.documentElement.lang = 'ko';
  expect(t('tool.done')).toBe(ko['tool.done']);
  expect(t('duration.minutesSeconds', { m: 2, s: 5 })).toBe('2분 5초');
  document.documentElement.lang = 'ko-KR';
  expect(currentLang()).toBe('ko');
  document.documentElement.lang = 'fr';
  expect(t('tool.done')).toBe(en['tool.done']);
});

function sourceFiles(dir: string): string[] {
  return readdirSync(dir).flatMap((name) => {
    const path = join(dir, name);
    if (statSync(path).isDirectory()) return sourceFiles(path);
    return /\.(ts|tsx)$/.test(name) && !/\.test\.tsx?$/.test(name) ? [path] : [];
  });
}

test('Hangul stays out of the code — only comments and the string files carry it', () => {
  const comments = /\/\*[\s\S]*?\*\/|\/\/[^\n]*/g;
  const offenders = sourceFiles(SRC).filter((file) => /[가-힣]/.test(readFileSync(file, 'utf8').replace(comments, '')));
  expect(offenders).toEqual([]);
});
