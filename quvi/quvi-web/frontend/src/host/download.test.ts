import { beforeEach, describe, expect, test, vi } from 'vitest';

const posted: { url: string; body: unknown }[] = [];
let recordStatus = 204;
vi.mock('../auth/token', () => ({
  authFetch: vi.fn(async (url: string, init: RequestInit) => {
    posted.push({ url, body: JSON.parse(String(init.body)) });
    return new Response(null, { status: recordStatus });
  }),
}));

import { CANVAS_FILE_TYPES, FILE_TYPES, MAX_FILE_BYTES, readAppFile, safeFileName, saveAppFile, type AppFile } from './download';

const PPTX = 'application/vnd.openxmlformats-officedocument.presentationml.presentation';
const XLSX = 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet';
const DOCX = 'application/vnd.openxmlformats-officedocument.wordprocessingml.document';
const request = (resource: Record<string, unknown>, type = 'resource') => ({ contents: [{ type, resource }] });

/**
 * invariant — the host saves an app's file only as one inline file of a type that is opened and not run, whose bytes are that
 * type and hold no macro, within the size cap, under a name it made safe; only after the person approves it in the console's dialog and the save is recorded, and never otherwise.
 *
 * Rule: QAP-I9
 */
describe('readAppFile', () => {
  test('one inline JSON file is taken, its type read without parameters and its size counted in UTF-8', () => {
    const file = readAppFile(request({ uri: 'file:///semantic-layer-export-v3.json', mimeType: 'application/json; charset=utf-8', text: '{"a":"가"}' }));
    expect(file).toEqual({ name: 'semantic-layer-export-v3.json', mimeType: 'application/json', text: '{"a":"가"}', bytes: 11 });
  });

  test.each([
    ['no contents', {}],
    ['two files', { contents: [request({ uri: 'a.txt', mimeType: 'text/plain', text: '' }).contents[0], request({ uri: 'b.txt', mimeType: 'text/plain', text: '' }).contents[0]] }],
    ['a link the host would fetch', { contents: [{ type: 'resource_link', uri: 'https://example.com/a.csv', name: 'a', mimeType: 'text/csv' }] }],
    ['a type that names nothing', request({ uri: 'a.stl', mimeType: 'application/octet-stream', blob: 'UEsDBA==' })],
    ['a ZIP archive', request({ uri: 'a.zip', mimeType: 'application/zip', blob: 'UEsDBA==' })],
    ['a script', request({ uri: 'a.js', mimeType: 'text/javascript', text: 'x()' })],
    ['a Windows program', request({ uri: 'a.exe', mimeType: 'application/vnd.microsoft.portable-executable', blob: 'TVqQAA==' })],
    ['a workbook of the type that holds macros', request({ uri: 'a.xlsm', mimeType: 'application/vnd.ms-excel.sheet.macroenabled.12', blob: 'UEsDBA==' })],
    ['a document of the type that holds macros', request({ uri: 'a.docm', mimeType: 'application/vnd.ms-word.document.macroenabled.12', blob: 'UEsDBA==' })],
    ['a PDF given as text', request({ uri: 'a.pdf', mimeType: 'application/pdf', text: '%PDF-1.7' })],
    ['HTML given as base64', request({ uri: 'a.html', mimeType: 'text/html', blob: 'PGI+MTwvYj4=' })],
    ['a presentation given as text', request({ uri: 'a.pptx', mimeType: PPTX, text: 'PK' })],
    ['a presentation that is not a ZIP package', request({ uri: 'a.pptx', mimeType: PPTX, blob: btoa('not a zip') })],
    ['a presentation that is not base64', request({ uri: 'a.pptx', mimeType: PPTX, blob: '***' })],
    ['SVG', request({ uri: 'a.svg', mimeType: 'image/svg+xml', text: '<svg/>' })],
    ['no type', request({ uri: 'a.txt', text: 'x' })],
  ])('refuses %s', (_case, params) => {
    expect(readAppFile(params)).toHaveProperty('refused');
  });

  test('a single-file HTML is taken as text and saved as .html', () => {
    expect(readAppFile(request({ uri: 'file:///report', mimeType: 'text/html', text: '<p>가</p>' })))
      .toEqual({ name: 'report.html', mimeType: 'text/html', text: '<p>가</p>', bytes: 10 });
  });

  test('a presentation is taken as base64, checked to be a ZIP package and counted in decoded bytes', () => {
    const zip = String.fromCharCode(0x50, 0x4b, 0x03, 0x04, 1, 2, 3);
    const file = readAppFile(request({ uri: 'file:///deck', mimeType: PPTX, blob: btoa(zip) }));
    expect(file).toMatchObject({ name: 'deck.pptx', mimeType: PPTX, bytes: 7 });
    expect(Array.from((file as AppFile).data!)).toEqual([0x50, 0x4b, 0x03, 0x04, 1, 2, 3]);
  });

  test('refuses a presentation over the cap before decoding it', () => {
    expect(readAppFile(request({ uri: 'a.pptx', mimeType: PPTX, blob: 'A'.repeat(MAX_FILE_BYTES * 2) }))).toHaveProperty('refused');
  });

  test('refuses a file over the cap, counted in UTF-8 bytes, and takes one at the cap', () => {
    expect(readAppFile(request({ uri: 'a.txt', mimeType: 'text/plain', text: 'a'.repeat(MAX_FILE_BYTES) }))).toHaveProperty('bytes', MAX_FILE_BYTES);
    expect(readAppFile(request({ uri: 'a.txt', mimeType: 'text/plain', text: 'a'.repeat(MAX_FILE_BYTES + 1) }))).toHaveProperty('refused');
    // a third as many characters, three bytes each
    expect(readAppFile(request({ uri: 'a.txt', mimeType: 'text/plain', text: '가'.repeat(MAX_FILE_BYTES / 3 + 1) }))).toHaveProperty('refused');
  });
});

const bytesOf = (text: string) => new TextEncoder().encode(text);
const base64 = (data: Uint8Array) => btoa(Array.from(data, (byte) => String.fromCharCode(byte)).join(''));

/** A ZIP of empty files with these names, as a writer that compresses nothing makes it. */
function zipOf(...names: string[]): Uint8Array {
  const record = (signature: number, length: number, name: string, fields: [number, number][]) => {
    const out = new Uint8Array(length + name.length);
    const view = new DataView(out.buffer);
    view.setUint32(0, signature, true);
    fields.forEach(([at, value]) => view.setUint16(at, value, true));
    out.set(bytesOf(name), length);
    return out;
  };
  const files = names.map((name) => record(0x04034b50, 30, name, [[26, name.length]]));
  const directory = names.map((name) => record(0x02014b50, 46, name, [[28, name.length]]));
  const size = (parts: Uint8Array[]) => parts.reduce((sum, part) => sum + part.length, 0);
  const end = record(0x06054b50, 22, '', [[8, names.length], [10, names.length], [12, size(directory)], [16, size(files)]]);
  return Uint8Array.from([...files, ...directory, end].flatMap((part) => Array.from(part)));
}

/** A binary STL of this many triangles behind an 80-byte header that begins with `header`. */
function binaryStl(triangles: number, header = ''): Uint8Array {
  const out = new Uint8Array(84 + triangles * 50);
  out.set(bytesOf(header));
  new DataView(out.buffer).setUint32(80, triangles, true);
  return out;
}

const TYPES = '[Content_Types].xml';
const PROGRAM = Uint8Array.from([0x4d, 0x5a, 0x90, 0x00, ...new Array(200).fill(0)]);
const TEXT_STL = 'solid box\n facet normal 0 0 1\n  outer loop\n   vertex 0 0 0\n   vertex 1 0 0\n   vertex 0 1 0\n  endloop\n endfacet\nendsolid box\n';
const STEP = "ISO-10303-21;\nHEADER;\nFILE_NAME('box');\nENDSEC;\nDATA;\nENDSEC;\nEND-ISO-10303-21;\n";
const OBJ = '# box\no box\nv 0 0 0\nv 1 0 0\nv 0 1 0\nf 1 2 3\n';

describe('the bytes of a file decide whether it is the type the app wrote', () => {
  test.each<[string, string, string, Uint8Array]>([
    ['a workbook', XLSX, 'xlsx', zipOf(TYPES, '_rels/.rels', 'xl/workbook.xml')],
    ['a document', DOCX, 'docx', zipOf(TYPES, 'word/document.xml')],
    ['a document whose main part is numbered', DOCX, 'docx', zipOf(TYPES, 'word/document2.xml')],
    ['a 3MF model', 'model/3mf', '3mf', zipOf(TYPES, '_rels/.rels', '3D/3dmodel.model')],
    ['a PDF', 'application/pdf', 'pdf', bytesOf('%PDF-1.7\n')],
    ['a PNG', 'image/png', 'png', Uint8Array.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 1])],
    ['a JPEG', 'image/jpeg', 'jpg', Uint8Array.from([0xff, 0xd8, 0xff, 0xe0])],
    ['a binary STL', 'model/stl', 'stl', binaryStl(2)],
    ['a binary STL whose header begins as the text one does', 'model/stl', 'stl', binaryStl(1, 'solid box')],
    ['a text STL', 'model/stl', 'stl', bytesOf(TEXT_STL)],
    ['a STEP', 'model/step', 'step', bytesOf(STEP)],
    ['an OBJ', 'model/obj', 'obj', bytesOf(OBJ)],
  ])('%s is taken', (_case, mimeType, extension, data) => {
    const file = readAppFile(request({ uri: 'file:///box', mimeType, blob: base64(data) }));
    expect(file).toMatchObject({ name: `box.${extension}`, mimeType, bytes: data.length });
    expect(Array.from((file as AppFile).data!)).toEqual(Array.from(data));
  });

  test.each([['model/stl', 'stl', TEXT_STL], ['model/step', 'step', STEP], ['model/obj', 'obj', OBJ]])('%s is taken as text too', (mimeType, extension, text) => {
    expect(readAppFile(request({ uri: 'file:///상자', mimeType, text }))).toEqual({ name: `상자.${extension}`, mimeType, text, bytes: text.length });
    expect(readAppFile(request({ uri: 'file:///상자', mimeType, text: 'Start-Process calc' }))).toHaveProperty('refused');
  });

  const CHECKED = Object.keys(FILE_TYPES).filter((type) => !/^(text\/|application\/json$)/.test(type));

  test.each(CHECKED)('a program, a script or another archive named %s is refused', (mimeType) => {
    const programs = [PROGRAM, Uint8Array.from([0x7f, 0x45, 0x4c, 0x46, 2, 1]), Uint8Array.from([0xcf, 0xfa, 0xed, 0xfe, 7]), bytesOf('#!/bin/sh\nv 1 2 3\n'), bytesOf('@echo off\r\n')];
    for (const data of programs) expect(readAppFile(request({ uri: 'file:///a', mimeType, blob: base64(data) }))).toHaveProperty('refused');
    if (mimeType !== PPTX) {
      expect(readAppFile(request({ uri: 'file:///a', mimeType, blob: base64(zipOf('setup.exe')) }))).toHaveProperty('refused');
    }
  });

  test('a program whose bytes also add up to a binary STL is refused', () => {
    expect(readAppFile(request({ uri: 'file:///a.stl', mimeType: 'model/stl', blob: base64(binaryStl(3, 'MZ')) }))).toHaveProperty('refused');
  });

  test.each(['model/stl', 'model/step', 'model/obj'])('megabytes of blank lines called %s are refused, not searched for minutes', (mimeType) => {
    const text = `solid${' \n'.repeat(1024 * 1024)}`;
    expect(readAppFile(request({ uri: 'file:///a', mimeType, text }))).toHaveProperty('refused');
  });

  test.each([
    ['a workbook with VBA', XLSX, zipOf(TYPES, 'xl/workbook.xml', 'xl/vbaProject.bin')],
    ['a workbook with VBA under another case', XLSX, zipOf(TYPES, 'xl/workbook.xml', 'XL\\VBAPROJECT.BIN')],
    ['a workbook with a macro sheet', XLSX, zipOf(TYPES, 'xl/workbook.xml', 'xl/macrosheets/sheet1.xml')],
    ['a document with VBA', DOCX, zipOf(TYPES, 'word/document.xml', 'word/vbaProject.bin')],
    ['a workbook called a document', DOCX, zipOf(TYPES, 'xl/workbook.xml')],
    ['a package without its list of types', XLSX, zipOf('xl/workbook.xml')],
    ['a package with something after its end', XLSX, Uint8Array.from([...zipOf(TYPES, 'xl/workbook.xml'), ...PROGRAM])],
    ['a program with a package behind it', XLSX, Uint8Array.from([...PROGRAM, ...zipOf(TYPES, 'xl/workbook.xml')])],
    ['a package cut short', XLSX, zipOf(TYPES, 'xl/workbook.xml').slice(0, -30)],
    ['a binary STL cut short', 'model/stl', binaryStl(3).slice(0, -1)],
  ])('refuses %s', (_case, mimeType, data) => {
    expect(readAppFile(request({ uri: 'file:///a', mimeType, blob: base64(data) }))).toHaveProperty('refused');
  });

  test.each([
    ['image/jpg', 'image/jpeg', Uint8Array.from([0xff, 0xd8, 0xff, 0xe0])],
    ['application/sla', 'model/stl', binaryStl(1)],
    ['application/vnd.ms-pki.stl', 'model/stl', binaryStl(1)],
    ['application/STEP', 'model/step', bytesOf(STEP)],
    ['application/vnd.ms-package.3dmanufacturing-3dmodel+xml', 'model/3mf', zipOf(TYPES, '3D/3dmodel.model')],
  ])('%s is read as %s, and checked as it', (written, mimeType, data) => {
    expect(readAppFile(request({ uri: 'file:///a', mimeType: written, blob: base64(data) }))).toMatchObject({ mimeType });
    expect(readAppFile(request({ uri: 'file:///a', mimeType: written, blob: base64(PROGRAM) }))).toHaveProperty('refused');
  });
});

describe('safeFileName', () => {
  test.each([
    ['file:///export.json', 'json', 'export.json'],
    ['file:///a/b/../../etc/passwd', 'txt', 'passwd.txt'],
    ['..\\..\\windows\\win.ini', 'txt', 'windows-win.ini.txt'],
    ['file:///feature%2Fsales%3Asummary.csv', 'csv', 'feature-sales-summary.csv'],
    ['file:///.hidden', 'txt', 'hidden.txt'],
    ['file:///report.html', 'txt', 'report.html.txt'],
    ['file:///invoice‮txt.exe', 'txt', 'invoice-txt.exe.txt'],
    ['file:///CON', 'txt', '_CON.txt'],
    ['file:///nul.json', 'json', '_nul.json'],
    ['file:///', 'json', 'download.json'],
    ['file:///...', 'csv', 'download.csv'],
    ['file:///DATA.JSON', 'json', 'DATA.json'],
    ['file:///a.json?x=1#y', 'json', 'a.json'],
    ['file:///part.stp', 'step', 'part.stp'],
    ['file:///part.STEP', 'step', 'part.step'],
    ['file:///photo.JPEG', 'jpg', 'photo.jpeg'],
    ['file:///photo.jpg', 'jpg', 'photo.jpg'],
    ['file:///box.exe', 'stl', 'box.exe.stl'],
    ['file:///book.xlsm', 'xlsx', 'book.xlsm.xlsx'],
    ['file:///%E0%A4%A', 'txt', '%E0%A4%A.txt'],
  ])('%s as %s is saved as %s', (uri, extension, expected) => {
    expect(safeFileName(uri, extension)).toBe(expected);
  });

  test('a long name is cut to 120 characters, extension kept', () => {
    const name = safeFileName(`file:///${'x'.repeat(300)}.json`, 'json');
    expect(name).toHaveLength(120);
    expect(name.endsWith('.json')).toBe(true);
  });
});

describe('saveAppFile', () => {
  const file: AppFile = { name: 'a.json', mimeType: 'application/json', text: '{}', bytes: 2 };

  beforeEach(() => {
    posted.length = 0;
    recordStatus = 204;
  });

  test('approved, it is recorded with the type and size only, then saved', async () => {
    const save = vi.fn();
    await expect(saveAppFile('admin', file, async () => true, save)).resolves.toBe('saved');
    expect(posted).toEqual([{ url: '/api/apps/admin/file-saves', body: { mimeType: 'application/json', bytes: 2 } }]);
    expect(save).toHaveBeenCalledWith(file);
  });

  test('declined, nothing is recorded or saved', async () => {
    const save = vi.fn();
    await expect(saveAppFile('admin', file, async () => false, save)).resolves.toBe('declined');
    expect(posted).toEqual([]);
    expect(save).not.toHaveBeenCalled();
  });

  test('a save that could not be recorded is not made', async () => {
    recordStatus = 503;
    const save = vi.fn();
    await expect(saveAppFile('admin', file, async () => true, save)).rejects.toThrow();
    expect(save).not.toHaveBeenCalled();
  });
});

// Purpose: invariant — a Canvas page saves only a type the conversation takes, and a picture only when its bytes are that picture;
// what an app may save is not widened by it. Rule: QAP-I17
describe('what a Canvas page may save', () => {
  const png = [0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 1];
  const blobOf = (bytes: number[]) => btoa(String.fromCharCode(...bytes));

  test.each([
    ['image/png', 'png', png],
    ['image/jpeg', 'jpg', [0xff, 0xd8, 0xff, 0xe0]],
    ['image/webp', 'webp', [0x52, 0x49, 0x46, 0x46, 1, 2, 3, 4, 0x57, 0x45, 0x42, 0x50]],
  ])('%s by its bytes', (mimeType, extension, bytes) => {
    const taken = request({ uri: 'file:///drawing', mimeType, blob: blobOf(bytes) });
    expect(readAppFile(taken, CANVAS_FILE_TYPES)).toMatchObject({ name: `drawing.${extension}`, bytes: bytes.length });
    expect(readAppFile(request({ uri: 'file:///drawing', mimeType, blob: btoa('<svg onload="x()">') }), CANVAS_FILE_TYPES)).toHaveProperty('refused');
  });

  test('an app saves no WebP, which only a conversation takes', () => {
    const webp = blobOf([0x52, 0x49, 0x46, 0x46, 1, 2, 3, 4, 0x57, 0x45, 0x42, 0x50]);
    expect(readAppFile(request({ uri: 'file:///drawing', mimeType: 'image/webp', blob: webp }))).toHaveProperty('refused');
  });

  test.each(['image/svg+xml', 'text/html', 'application/zip', 'model/obj', 'constructor'])('not %s', (mimeType) => {
    expect(readAppFile(request({ uri: 'file:///x', mimeType, text: 'x' }), CANVAS_FILE_TYPES)).toHaveProperty('refused');
  });
});
