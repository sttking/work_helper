// Purpose: invariant — in the Canvas and in the app a draft becomes, the chart kit speaks the language the console put in the frame's
// address, whatever the browser's is, in the same words an app made from a report uses.
//
// Rule: CR-I31
import { test } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import vm from 'node:vm';

const kit = (file) => fs.readFileSync(new URL('../_kit/' + file, import.meta.url), 'utf8');

function pageWith(hash, browserLanguage) {
    const page = vm.createContext({ URLSearchParams, location: { hash }, navigator: { language: browserLanguage } });
    page.window = page;
    for (const file of ['report-kit-words.js', 'report-kit.js']) vm.runInContext(kit(file), page, { filename: file });
    return page;
}

test('the kit speaks the language of the address, and the browser\'s only where the address carries none', () => {
    assert.equal(pageWith('#nonce=n1&lang=ko', 'en-US').quvi.format.number(123456789, 'auto'), '1.2억');
    assert.equal(pageWith('#nonce=n1&lang=en', 'ko-KR').quvi.format.number(123456789, 'auto'), '123.5M');
    assert.equal(pageWith('', 'ko-KR').__qvKitWords.empty, '데이터 없음');
    assert.equal(pageWith('', 'fr-FR').__qvKitWords.empty, 'No data');
});

test('the words are the ones an app made from a report uses', () => {
    const literal = /\{\s*ko: \{[\s\S]*?\},\s*en: \{[\s\S]*?\}\s*\}/;
    const wordsIn = (file) => JSON.parse(JSON.stringify(vm.runInNewContext('(' + kit(file).match(literal)[0] + ')')));
    assert.deepEqual(wordsIn('report-kit-words.js'), wordsIn('report-compat.js'));
});
