import { afterEach, expect, test, vi } from 'vitest';
import { downloadInstaller } from '../desktop/api';
import { downloadRoomFile } from '../messages/api';
import { downloadFile } from '../session/api';

// boundary — the page holds a whole file before the desktop app sees a download, so the app knows of one on its way by the page's word alone:
// said before the server is asked, and ended by the address it is saved from or by null.
// Rule: SHL-C16, SHL-C22

afterEach(() => {
  delete (window as { quringNative?: unknown }).quringNative;
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

function inApp(answer: () => Response) {
  const told: string[] = [];
  vi.stubGlobal('URL', Object.assign(URL, { createObjectURL: () => 'blob:x', revokeObjectURL: () => undefined }));
  vi.stubGlobal('fetch', vi.fn(async (url: string) => {
    if (/files|download/.test(String(url))) told.push('asked');
    return answer();
  }));
  vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (this: HTMLAnchorElement) { told.push(`saved ${this.download}`); });
  const keys: string[] = [];
  (window as { quringNative?: unknown }).quringNative = {
    downloads: {
      coming: (key: string, name: string) => { keys.push(key); told.push(`coming ${name}`); },
      came: (key: string, url: string | null) => { expect(key).toBe(keys.at(-1)); told.push(`came ${url}`); },
    },
  };
  return { told, keys };
}

const ways: [string, () => Promise<void>][] = [
  ['a.csv', () => downloadFile('c1', 'outputs/a.csv')],
  ['b.pdf', () => downloadRoomFile('r1', { id: 'f1', name: 'b.pdf', size: 1 })],
  ['Setup.exe', () => downloadInstaller('windows', 'Setup.exe')],
];

test('the desktop app hears of every file from the press until it is saved, each by a key of its own', async () => {
  const { told, keys } = inApp(() => new Response('x'));
  for (const [name, save] of ways) {
    told.length = 0;
    await save();
    expect(told).toEqual([`coming ${name}`, 'asked', 'came blob:x', `saved ${name}`]);
  }
  expect(new Set(keys).size).toBe(ways.length);
});

test('one that could not be read is ended too, and still fails for the screen', async () => {
  const { told } = inApp(() => new Response('{}', { status: 404 }));
  for (const [name, save] of ways) {
    told.length = 0;
    await expect(save()).rejects.toThrow();
    expect(told).toEqual([`coming ${name}`, 'asked', 'came null']);
  }
});

test('an app from before this, and a browser, save as they did', async () => {
  const { told } = inApp(() => new Response('x'));
  for (const native of [{ downloads: { expect() {} } }, undefined]) {
    (window as { quringNative?: unknown }).quringNative = native;
    told.length = 0;
    await downloadFile('c1', 'a.csv');
    expect(told).toEqual(['asked', 'saved a.csv']);
  }
});
