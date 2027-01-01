// Purpose: boundary — the Query Guard upload reads a spreadsheet in the frame as web_quvi's server read it (first column only,
// header row skipped, blank cells dropped, values trimmed, each SQL with its sheet row number): CSV in UTF-8 / BOM / MS949 with
// RFC 4180 quoting and every line end, xlsx straight from its zip (stored and deflated parts, the workbook's first sheet, shared,
// inline, numeric and boolean cells), and the refusals the screen words come from — xls, other files, unreadable zips, an unclosed quote.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFirstColumn } from '../admin/query-guard/core/sheet-first-column.js';

const file = (name, bytes) => ({ name, arrayBuffer: async () => bytes.buffer.slice(bytes.byteOffset, bytes.byteOffset + bytes.byteLength) });
const utf8 = s => new TextEncoder().encode(s);
const csv = (text, name = 'sqls.csv') => readFirstColumn(file(name, typeof text === 'string' ? utf8(text) : text));
const rejects = (promise, fields) => assert.rejects(promise, e => { assert.deepEqual({ ...fields }, pick(e, Object.keys(fields))); return true; });
const pick = (o, keys) => Object.fromEntries(keys.map(k => [k, o[k]]));

// ── tiny zip writer ──

const CRC_TABLE = Array.from({ length: 256 }, (_, n) => {
    let c = n;
    for (let k = 0; k < 8; k++) c = c & 1 ? 0xEDB88320 ^ (c >>> 1) : c >>> 1;
    return c >>> 0;
});
const crc32 = b => { let c = ~0; for (const x of b) c = CRC_TABLE[(c ^ x) & 0xFF] ^ (c >>> 8); return ~c >>> 0; };

async function deflateRaw(bytes) {
    const stream = new Blob([bytes]).stream().pipeThrough(new CompressionStream('deflate-raw'));
    return new Uint8Array(await new Response(stream).arrayBuffer());
}

/** parts: [[name, text, 'stored' | 'deflate']] in zip order. */
async function zip(parts) {
    const locals = [], centrals = [];
    let offset = 0;
    for (const [name, text, how = 'deflate'] of parts) {
        const raw = utf8(text), nameBytes = utf8(name);
        const data = how === 'stored' ? raw : await deflateRaw(raw);
        const method = how === 'stored' ? 0 : 8, crc = crc32(raw);
        const local = new Uint8Array(30 + nameBytes.length + data.length), lv = new DataView(local.buffer);
        lv.setUint32(0, 0x04034b50, true); lv.setUint16(4, 20, true); lv.setUint16(8, method, true);
        lv.setUint32(14, crc, true); lv.setUint32(18, data.length, true); lv.setUint32(22, raw.length, true);
        lv.setUint16(26, nameBytes.length, true);
        local.set(nameBytes, 30); local.set(data, 30 + nameBytes.length);
        const central = new Uint8Array(46 + nameBytes.length), cv = new DataView(central.buffer);
        cv.setUint32(0, 0x02014b50, true); cv.setUint16(4, 20, true); cv.setUint16(6, 20, true); cv.setUint16(10, method, true);
        cv.setUint32(16, crc, true); cv.setUint32(20, data.length, true); cv.setUint32(24, raw.length, true);
        cv.setUint16(28, nameBytes.length, true); cv.setUint32(42, offset, true);
        central.set(nameBytes, 46);
        locals.push(local); centrals.push(central);
        offset += local.length;
    }
    const cdSize = centrals.reduce((n, c) => n + c.length, 0);
    const eocd = new Uint8Array(22), ev = new DataView(eocd.buffer);
    ev.setUint32(0, 0x06054b50, true); ev.setUint16(8, parts.length, true); ev.setUint16(10, parts.length, true);
    ev.setUint32(12, cdSize, true); ev.setUint32(16, offset, true);
    const out = new Uint8Array(offset + cdSize + 22);
    let p = 0;
    for (const chunk of [...locals, ...centrals, eocd]) { out.set(chunk, p); p += chunk.length; }
    return out;
}

const NS = 'xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" '
    + 'xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"';
const REL = 'http://schemas.openxmlformats.org/officeDocument/2006/relationships';
const sheetXml = rows => `<?xml version="1.0" encoding="UTF-8" standalone="yes"?><worksheet ${NS}><sheetData>${rows}</sheetData></worksheet>`;

/** sheets: [[target, xml]] — the workbook lists them in this order; zip order is reversed so the file order is not the answer. */
async function xlsx(sheets, { shared, how = 'deflate' } = {}) {
    const wb = `<?xml version="1.0"?><workbook ${NS}><sheets>`
        + sheets.map(([, ], i) => `<sheet name="S${i}" sheetId="${i + 1}" r:id="rId${i + 1}"/>`).join('') + '</sheets></workbook>';
    const rels = `<?xml version="1.0"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">`
        + sheets.map(([target], i) => `<Relationship Id="rId${i + 1}" Type="${REL}/worksheet" Target="${target}"/>`).join('')
        + (shared ? `<Relationship Target="sharedStrings.xml" Id="rId99" Type="${REL}/sharedStrings"/>` : '')
        + '</Relationships>';
    const rootRels = `<?xml version="1.0"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">`
        + `<Relationship Id="rId1" Type="${REL}/officeDocument" Target="xl/workbook.xml"/></Relationships>`;
    const parts = [['_rels/.rels', rootRels, how], ['xl/workbook.xml', wb, how], ['xl/_rels/workbook.xml.rels', rels, how]];
    if (shared) parts.push(['xl/sharedStrings.xml', `<?xml version="1.0"?><sst ${NS}>${shared}</sst>`, how]);
    for (const [target, xml] of [...sheets].reverse()) {
        parts.push([target.startsWith('/') ? target.slice(1) : 'xl/' + target, xml, how]);
    }
    return file('sqls.xlsx', await zip(parts));
}

// ── CSV ──

test('csv: the header is skipped, line is the record number, blank records and blank first cells are dropped, values trimmed', async () => {
    const rows = await csv('sql,memo\n  SELECT 1  ,a\n\n,only memo\n , \nSELECT 2\n');
    assert.deepEqual(rows, [{ line: 2, sql: 'SELECT 1' }, { line: 6, sql: 'SELECT 2' }]);
});

test('csv: a quoted field keeps commas, line ends and "" quotes, and the next record keeps its own number', async () => {
    const rows = await csv('sql\r\n"SELECT a,\r\n b FROM t WHERE c = ""x"""\r\nSELECT 3\r\n');
    assert.deepEqual(rows, [{ line: 2, sql: 'SELECT a,\r\n b FROM t WHERE c = "x"' }, { line: 3, sql: 'SELECT 3' }]);
});

test('csv: a quote inside a field is a plain character, and a last quoted field may end the file', async () => {
    assert.deepEqual(await csv('h\nSELECT \'5\'\'11"\'\n"SELECT 9"'),
        [{ line: 2, sql: 'SELECT \'5\'\'11"\'' }, { line: 3, sql: 'SELECT 9' }]);
});

test('csv: CR-only line ends (Mac Excel) split records', async () => {
    assert.deepEqual(await csv('h\rSELECT 1\rSELECT 2'), [{ line: 2, sql: 'SELECT 1' }, { line: 3, sql: 'SELECT 2' }]);
});

test('csv: a UTF-8 BOM is stripped and the name test is case-insensitive', async () => {
    const bytes = new Uint8Array([0xEF, 0xBB, 0xBF, ...utf8('sql\nSELECT \'가\'')]);
    assert.deepEqual(await csv(bytes, 'SQLS.CSV'), [{ line: 2, sql: 'SELECT \'가\'' }]);
});

test('csv: UTF-16LE with its BOM is read in that charset', async () => {
    const text = 'sql\nSELECT \'나\'';
    const bytes = new Uint8Array(2 + text.length * 2);
    bytes.set([0xFF, 0xFE]);
    for (let i = 0; i < text.length; i++) new DataView(bytes.buffer).setUint16(2 + i * 2, text.charCodeAt(i), true);
    assert.deepEqual(await csv(bytes), [{ line: 2, sql: 'SELECT \'나\'' }]);
});

test('csv: bytes that are not UTF-8 are read as MS949 (Korean Windows Excel saves CSV that way)', async () => {
    const bytes = new Uint8Array([...utf8('sql\nSELECT \''), 0xB0, 0xA1, ...utf8('\'')]);   // 0xB0A1 = 가
    assert.deepEqual(await csv(bytes), [{ line: 2, sql: 'SELECT \'가\'' }]);
});

test('csv: an unclosed quote is refused with the record it opened in', async () => {
    await rejects(csv('sql\nSELECT 1\n"SELECT 2,\nSELECT 3\n'), { code: 'csvUnclosedQuote', row: 3 });
});

test('csv: a full-width-space-only cell is blank as Java isBlank sees it', async () => {
    assert.deepEqual(await csv('sql\n' + String.fromCharCode(0x3000) + '\nSELECT 1'), [{ line: 3, sql: 'SELECT 1' }]);
});

// ── XLSX ──

const SHARED = '<si><t>sql</t></si>'
    + '<si><t xml:space="preserve">  SELECT 1  </t></si>'
    + '<si><r><rPr><b/></rPr><t>SELECT </t></r><r><t>&apos;a&amp;b&apos;</t></r><rPh sb="0" eb="1"><t>ルビ</t></rPh></si>'
    + '<si><t>memo</t></si>';

const MAIN = sheetXml(
    '<row r="1"><c r="A1" t="s"><v>0</v></c><c r="B1" t="s"><v>3</v></c></row>'
    + '<row r="2"><c r="A2" t="s"><v>1</v></c></row>'
    + '<row r="3"><c r="A3" t="s"><v>2</v></c><c r="B3" t="s"><v>3</v></c></row>'
    + '<row r="5"><c r="A5" t="inlineStr"><is><t>SELECT_x000D_\n2</t></is></c></row>'
    + '<row r="6"><c r="B6" t="s"><v>3</v></c></row>'
    + '<row r="7"><c r="A7"><v>3.9</v></c></row>'
    + '<row r="8"><c r="A8" t="n"><v>-3.9</v></c></row>'
    + '<row r="9"><c r="A9" t="b"><v>1</v></c></row>'
    + '<row r="10"><c r="A10" t="b"><v>0</v></c></row>'
    + '<row r="11"><c r="A11" t="str"><f>"SEL"&amp;"ECT 4"</f><v>SELECT 4</v></c></row>'
    + '<row r="12"><c r="A12" t="e"><f>1/0</f><v>#DIV/0!</v></c></row>'
    + '<row r="13"><c r="A13" s="1"/></row>'
    + '<row r="14" spans="1:2"><c r="AA14" t="inlineStr"><is><t>not A</t></is></c></row>');

const EXPECTED = [
    { line: 2, sql: 'SELECT 1' },
    { line: 3, sql: 'SELECT \'a&b\'' },
    { line: 5, sql: 'SELECT\r\n2' },
    { line: 7, sql: '3' },
    { line: 8, sql: '-3' },
    { line: 9, sql: 'true' },
    { line: 10, sql: 'false' },
    { line: 11, sql: 'SELECT 4' },
];

test('xlsx (deflated): column A of the first sheet as POI reads it — shared, rich (no phonetic run), inline, numeric, boolean and formula cells, Excel row numbers kept across gaps', async () => {
    assert.deepEqual(await readFirstColumn(await xlsx([['worksheets/sheet1.xml', MAIN]], { shared: SHARED })), EXPECTED);
});

test('xlsx (stored): the same rows from uncompressed parts', async () => {
    assert.deepEqual(await readFirstColumn(await xlsx([['worksheets/sheet1.xml', MAIN]], { shared: SHARED, how: 'stored' })), EXPECTED);
});

test('xlsx: the first sheet is the workbook\'s first, not the first file name; an absolute target resolves from the package root', async () => {
    const first = sheetXml('<row r="1"><c r="A1" t="inlineStr"><is><t>h</t></is></c></row>'
        + '<row r="2"><c r="A2" t="inlineStr"><is><t>FROM SHEET2</t></is></c></row>');
    const other = sheetXml('<row r="2"><c r="A2" t="inlineStr"><is><t>FROM SHEET1</t></is></c></row>');
    const book = await xlsx([['/xl/worksheets/sheet2.xml', first], ['worksheets/sheet1.xml', other]]);
    assert.deepEqual(await readFirstColumn(book), [{ line: 2, sql: 'FROM SHEET2' }]);
});

test('xlsx: rows and cells without r count by their order', async () => {
    const sheet = sheetXml('<row><c t="inlineStr"><is><t>h</t></is></c></row>'
        + '<row><c t="inlineStr"><is><t>SELECT 1</t></is></c><c t="inlineStr"><is><t>memo</t></is></c></row>'
        + '<row><c/><c t="inlineStr"><is><t>B only</t></is></c></row>');
    assert.deepEqual(await readFirstColumn(await xlsx([['worksheets/sheet1.xml', sheet]])), [{ line: 2, sql: 'SELECT 1' }]);
});

// ── refusals ──

test('xls is refused with its own code, any other file with unsupported', async () => {
    await rejects(readFirstColumn(file('old.XLS', utf8('x'))), { code: 'xls' });
    await rejects(readFirstColumn(file('sqls.txt', utf8('x'))), { code: 'unsupported' });
    await rejects(readFirstColumn({ arrayBuffer: async () => new ArrayBuffer(0) }), { code: 'unsupported' });
});

test('an xlsx that is not a zip (encrypted / DRM) or has no workbook is unreadable', async () => {
    await rejects(readFirstColumn(file('drm.xlsx', new Uint8Array([0xD0, 0xCF, 0x11, 0xE0, ...utf8('garbage bytes, not a zip')]))),
        { code: 'unreadable' });
    await rejects(readFirstColumn(file('empty.xlsx', await zip([['docProps/app.xml', '<x/>']]))), { code: 'unreadable' });
});
