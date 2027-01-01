import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join, relative } from 'node:path';
import { expect, test } from 'vitest';
import { THEMES } from '../theme';
import { WEB_QUVI_COLOURS } from './web-quvi-colours';

// Screen code names colours only through design tokens, and every theme sets every colour token itself — a literal in a
// screen, or a token a theme leaves out, shows one theme's value in the other without failing anywhere.

const SRC = join(__dirname, '..');
const TOKENS = join(__dirname, 'tokens.css');
// Copied from web_quvi as it was (a code theme among them) — not screen code.
const VENDOR = join(SRC, 'vendor');

function filesUnder(dir: string): string[] {
  return readdirSync(dir).flatMap((name) => {
    const path = join(dir, name);
    if (path === VENDOR) return [];
    return statSync(path).isDirectory() ? filesUnder(path) : [path];
  });
}

const NAMED = ['white', 'black', 'red', 'green', 'blue', 'yellow', 'orange', 'purple', 'pink', 'gray', 'grey', 'silver', 'navy', 'teal'];
const LITERAL_RE = new RegExp(`#[0-9a-fA-F]{3,8}\\b|\\b(?:rgba?|hsla?|hwb|lab|lch|oklab|oklch|color)\\(|\\b(?:${NAMED.join('|')})\\b`, 'i');
// Custom property names are names, not values — `--fill-category-blue` is the token, not the colour.
const LITERAL = { test: (value: string) => LITERAL_RE.test(value.replace(/--[\w-]+/g, '')) };

/** The value side of every declaration, comments dropped — selectors such as `#root` are not values. */
function cssValues(css: string): string[] {
  const body = css.replace(/\/\*[\s\S]*?\*\//g, '');
  return [...body.matchAll(/\{([^{}]*)\}/g)].flatMap((block) =>
    block[1].split(';').map((decl) => decl.slice(decl.indexOf(':') + 1).trim()).filter((v) => v !== ''),
  );
}

test('no stylesheet but the token sheet writes a colour literal', () => {
  const found = filesUnder(SRC)
    .filter((f) => f.endsWith('.css') && f !== TOKENS)
    .flatMap((f) => cssValues(readFileSync(f, 'utf8')).filter((v) => LITERAL.test(v)).map((v) => `${relative(SRC, f)}: ${v}`));
  expect(found).toEqual([]);
});

test('no component writes a colour literal into an inline style', () => {
  const style = /style=\{\{([^}]*)\}\}/g;
  const found = filesUnder(SRC)
    .filter((f) => f.endsWith('.tsx') && !f.endsWith('.test.tsx'))
    .flatMap((f) => [...readFileSync(f, 'utf8').matchAll(style)].filter((m) => LITERAL.test(m[1])).map((m) => `${relative(SRC, f)}: ${m[0]}`));
  expect(found).toEqual([]);
});

const LIGHT = ':root';
const DARK = ":root[data-theme='dark']";

/** name → value of every colour token one theme block of the token sheet declares. */
function themeColours(selector: string): Map<string, string> {
  const css = readFileSync(TOKENS, 'utf8');
  const start = css.indexOf(`${selector} {`);
  const block = css.slice(start, css.indexOf('}', start));
  return new Map(
    [...block.matchAll(/(--[\w-]+):\s*([^;]+);/g)].filter(([, , v]) => LITERAL.test(v)).map(([, name, v]) => [name, v.trim()]),
  );
}

test('the dark theme sets every colour token the light one sets, and nothing else', () => {
  const light = themeColours(LIGHT);
  const dark = themeColours(DARK);
  expect([...light.keys()].filter((n) => !dark.has(n))).toEqual([]);
  expect([...dark.keys()].filter((n) => !light.has(n))).toEqual([]);
});

test('every palette sets every colour token, so none shows the plain theme through', () => {
  const light = themeColours(LIGHT);
  for (const { id } of THEMES.filter((t) => t.id !== t.scheme)) {
    const palette = themeColours(`:root[data-palette='${id}']`);
    expect([id, [...light.keys()].filter((n) => !palette.has(n))]).toEqual([id, []]);
    expect([id, [...palette.keys()].filter((n) => !light.has(n))]).toEqual([id, []]);
  }
});

// The colours are web_quvi's — the ones customers have been shown — not ones quring-web picked for itself.
test('every colour token holds its web_quvi value, light and dark', () => {
  const same = (a: string, b: string) => a.replace(/\s+/g, '').toLowerCase() === b.replace(/\s+/g, '').toLowerCase();
  for (const [theme, selector] of [['light', LIGHT], ['dark', DARK]] as const) {
    const declared = themeColours(selector);
    expect([...declared.keys()].filter((n) => !(n in WEB_QUVI_COLOURS))).toEqual([]);
    expect(Object.keys(WEB_QUVI_COLOURS).filter((n) => !declared.has(n))).toEqual([]);
    const differs = [...declared]
      .filter(([name, value]) => !same(value, WEB_QUVI_COLOURS[name][theme].value))
      .map(([name, value]) => `${theme} ${name}: ${value}, web_quvi ${WEB_QUVI_COLOURS[name][theme].from} is ${WEB_QUVI_COLOURS[name][theme].value}`);
    expect(differs).toEqual([]);
  }
});

test('the checks catch what they look for', () => {
  expect(cssValues('.a { color: #fff; } #root { margin: 0 }').filter((v) => LITERAL.test(v))).toEqual(['#fff']);
  expect(LITERAL.test('rgb(0 0 0 / 0.5)')).toBe(true);
  expect(LITERAL.test('1px solid white')).toBe(true);
  expect(LITERAL.test('var(--text-primary)')).toBe(false);
  expect(LITERAL.test('transparent')).toBe(false);
  expect(LITERAL.test('var(--text-category-blue)')).toBe(false);
});
