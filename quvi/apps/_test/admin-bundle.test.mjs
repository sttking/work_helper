// Purpose: invariant — the admin app's bundle stands on its own inside the sandbox: every file it loads is in the bundle
// (its own or the shared _kit — never a web_quvi path), its page runs no inline script, every tool it calls is one its
// manifest declares (the host refuses any other), and its colours come only from the shared tokens — the SQL code theme,
// copied as it was, being the one stylesheet with values of its own.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { existsSync, readdirSync, readFileSync, statSync } from 'node:fs';
import { dirname, join, normalize, relative } from 'node:path';
import { fileURLToPath } from 'node:url';

const APPS = join(dirname(fileURLToPath(import.meta.url)), '..');
const APP = join(APPS, 'admin');
const KIT = join(APPS, '_kit');
const CODE_THEME = join(APP, 'css', 'sql-theme.css');

function filesUnder(dir) {
    return readdirSync(dir).flatMap(name => {
        const path = join(dir, name);
        return statSync(path).isDirectory() ? filesUnder(path) : [path];
    });
}

// The bundle as quring-web serves it: the app's files, and _kit/ beside them.
function resolveInBundle(from, ref) {
    const target = normalize(join(dirname(from), ref));
    const inKit = relative(APP, target).startsWith('_kit' + '/');
    return inKit ? join(KIT, relative(join(APP, '_kit'), target)) : target;
}

const files = filesUnder(APP);
const html = readFileSync(join(APP, 'index.html'), 'utf8');

test('every file the page and its modules load is in the bundle', () => {
    const refs = [...html.matchAll(/<(?:link|script)\b[^>]*\b(?:href|src)="([^"]+)"/g)].map(m => [join(APP, 'index.html'), m[1]]);
    for (const file of files.filter(f => f.endsWith('.js'))) {
        const js = readFileSync(file, 'utf8');
        for (const m of js.matchAll(/(?:^|\n)\s*import\s+(?:[^'"]*?\sfrom\s+)?['"]([^'"]+)['"]/g)) refs.push([file, m[1]]);
        // 화면 모듈은 그 화면이 처음 설 때 싣는다(registry.js).
        for (const m of js.matchAll(/\bimport\(\s*['"]([^'"]+)['"]\s*\)/g)) refs.push([file, m[1]]);
    }
    assert.ok(refs.length > 10);
    const outside = refs.filter(([from, ref]) => {
        if (!ref.startsWith('./') && !ref.startsWith('../')) return true;
        const target = resolveInBundle(from, ref);
        const inBundle = !relative(APP, target).startsWith('..') || !relative(KIT, target).startsWith('..');
        return !inBundle || !existsSync(target);
    }).map(([from, ref]) => relative(APPS, from) + ' → ' + ref);
    assert.deepEqual(outside, []);
});

test('the page runs no inline script and no inline handler', () => {
    assert.doesNotMatch(html, /<script(?![^>]*\bsrc=)[^>]*>/);
    assert.doesNotMatch(html, /\son[a-z]+=/i);
});

test('the tools the app calls are the tools its manifest declares', () => {
    const manifest = JSON.parse(readFileSync(join(APP, 'manifest.json'), 'utf8'));
    const declared = Object.values(manifest.tools).flat().sort();
    // 도구를 부르는 곳은 core/*-api.js 뿐이다(sl-api.js 와 그 read·listed·write 를 쓰는 화면별 api).
    const api = readdirSync(join(APP, 'core')).filter(f => f.endsWith('-api.js'))
        .map(f => readFileSync(join(APP, 'core', f), 'utf8')).join('\n');
    const called = [...new Set([...api.matchAll(/(?:read|listed|write|botData|areaBody|bodyOf|screenData)\('([A-Za-z]+)'/g)].map(m => m[1]))].sort();
    assert.deepEqual(called, declared);
    assert.deepEqual(Object.keys(manifest.tools), ['quvi-data'], 'one attached server: the one door announces quvi-data');
});

const COLOUR = /#[0-9a-fA-F]{3,8}\b|\b(?:rgba?|hsla?|hwb|lab|lch|oklab|oklch|color)\(|\b(?:white|black|red|green|blue|yellow|orange|purple|pink|gray|grey|silver|navy|teal)\b/i;

function declarations(css) {
    const body = css.replace(/\/\*[\s\S]*?\*\//g, '');
    return [...body.matchAll(/\{([^{}]*)\}/g)].flatMap(block => block[1].split(';').map(d => d.trim()).filter(Boolean));
}

test('no stylesheet of the app but the code theme writes a colour literal', () => {
    const found = files.filter(f => f.endsWith('.css') && f !== CODE_THEME).flatMap(f =>
        declarations(readFileSync(f, 'utf8'))
            .map(d => d.slice(d.indexOf(':') + 1).replace(/--[\w-]+/g, ''))
            .filter(v => COLOUR.test(v))
            .map(v => relative(APP, f) + ': ' + v.trim()));
    assert.deepEqual(found, []);
});

test('every variable the app\'s stylesheets read is a token or one they set themselves', () => {
    const sheets = [join(KIT, 'tokens.css'), ...files.filter(f => f.endsWith('.css'))].map(f => readFileSync(f, 'utf8'));
    const set = new Set(sheets.flatMap(css => [...css.matchAll(/(--[\w-]+)\s*:/g)].map(m => m[1])));
    const read = new Set(sheets.flatMap(css => [...css.matchAll(/var\((--[\w-]+)\s*\)/g)].map(m => m[1])));
    assert.deepEqual([...read].filter(name => !set.has(name)).sort(), []);
});
