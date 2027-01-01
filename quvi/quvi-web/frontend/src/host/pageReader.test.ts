import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { afterEach, expect, it, vi } from 'vitest';

// Purpose: invariant - of a field the reader of an app's page tells its name and whether something is in it, never what the person typed,
// also where the label that names the field holds it. The script is run as it ships.
// Rule: QAP-C21

// The same place from the repository and from the js-test stage of the image.
const READER = readFileSync(resolve(process.cwd(), '../src/main/resources/apps-reader/reader.js'), 'utf8');

/** What the script answers the page that framed it. */
function linesOf(html: string): string[] {
  document.body.innerHTML = html;
  document.elementFromPoint = () => null;
  // The reader stops after a second, and the first look at a style takes longer than that on a busy build machine.
  vi.spyOn(Date, 'now').mockReturnValue(0);
  const host = 'https://console.test';
  const parent = {};
  let hear: (e: unknown) => void = () => undefined;
  const frame = { parent, innerWidth: 800, innerHeight: 600, addEventListener: (_: string, listener: typeof hear) => { hear = listener; } };
  new Function('window', 'location', READER)(frame, { hash: `#host=${encodeURIComponent(host)}` });
  const answer = vi.fn();
  hear({ source: parent, origin: host, data: { type: 'quring-read-page', seen: { left: 0, top: 0, right: 800, bottom: 600 } }, ports: [{ postMessage: answer }], stopImmediatePropagation: () => undefined });
  return answer.mock.calls[0][0].lines.map(([text]: [string]) => text);
}

afterEach(() => { vi.restoreAllMocks(); document.body.innerHTML = ''; });

it('names a field by the label around it without what was typed there', () => {
  expect(linesOf('<div><label>Note <textarea>my draft</textarea></label></div>')).toEqual(['Note [Note, filled in]']);
  expect(linesOf('<div><label>Note <textarea></textarea></label></div>')).toEqual(['Note [Note, empty]']);
  expect(linesOf('<div><label>Month <select><option>Jan</option><option selected>Feb</option></select></label></div>')).toEqual(['Month [Month: Feb]']);
});

it('takes no name from a field that another one points at', () => {
  expect(linesOf('<textarea id="t">my draft</textarea><input aria-labelledby="t" value="more">')).toEqual(['[field, filled in] [field, filled in]']);
});
