/**
 * 올린 시트의 첫 열 SQL 을 시트 행 번호와 함께 읽는다 — web_quvi 서버가 하던 읽기(QueryGuardController#readFirstColumnSqls ·
 * SpreadsheetParser · CsvText)를 frame 안으로 옮긴 것이다. 앱은 sandbox iframe 이라 파일을 받아 줄 서버가 없다.
 *
 * 오류는 `code`(csv 는 `row` 도)만 싣는다 — 화면 문장은 부르는 쪽이 code 로 고른다.
 * xls(BIFF)는 읽지 않는다: 서버는 POI 로 읽었지만 여기서 BIFF 를 다시 짜느니 xlsx·csv 로 저장해 달라고 하는 편이 낫다.
 */

/** → [{ line, sql }] — 첫 열의 빈 칸이 아닌 값(trim), line 은 시트 행 번호(머리 행이 1행이고 건너뛴다). */
export async function readFirstColumn(file) {
    const lower = String(file && file.name || '').toLowerCase();
    let rows;
    if (lower.endsWith('.csv')) rows = csvFirstColumn(decodeText(new Uint8Array(await file.arrayBuffer())));
    else if (lower.endsWith('.xlsx')) rows = await xlsxFirstColumn(new Uint8Array(await file.arrayBuffer()));
    else if (lower.endsWith('.xls')) throw fail('xls');
    else throw fail('unsupported');
    return rows.filter(r => !isJavaBlank(r.sql)).map(r => ({ line: r.line, sql: javaTrim(r.sql) }));
}

function fail(code, extra) {
    return Object.assign(new Error('sheet: ' + code), { code }, extra);
}

// Java String.isBlank(Character.isWhitespace) 과 trim(<= U+0020) 은 서로 다른 글자를 본다 — 서버는 isBlank 로 거르고 trim 으로 깎았다.
// 하나로 합치면 전각 공백만 든 칸이 SQL 로 올라간다.
const isJavaWhitespace = c => (c >= 0x09 && c <= 0x0D) || (c >= 0x1C && c <= 0x20) || c === 0x1680
    || (c >= 0x2000 && c <= 0x200A && c !== 0x2007) || c === 0x2028 || c === 0x2029 || c === 0x205F || c === 0x3000;
const isJavaBlank = s => [...s].every(ch => isJavaWhitespace(ch.codePointAt(0)));
const javaTrim = s => s.replace(/^[\x00-\x20]+|[\x00-\x20]+$/g, '');

// ── CSV ──────────────────────────────────────────────────────────

// BOM 이 있으면 그 인코딩, 없으면 엄격한 UTF-8, 안 읽히면 MS949(WHATWG 'euc-kr' 이 windows-949 전체다).
// BOM 은 인코딩 선언이라 그 인코딩으로 안 읽히면 MS949 로 내려가지 않는다 — 내려가면 UTF-16 파일이 조용히 깨진다.
function decodeText(b) {
    const bom = b[0] === 0xEF && b[1] === 0xBB && b[2] === 0xBF ? ['utf-8', 3]
        : b[0] === 0xFE && b[1] === 0xFF ? ['utf-16be', 2]
        : b[0] === 0xFF && b[1] === 0xFE ? ['utf-16le', 2] : null;
    try {
        return new TextDecoder(bom ? bom[0] : 'utf-8', { fatal: true, ignoreBOM: true }).decode(b.subarray(bom ? bom[1] : 0));
    } catch (e) {
        if (bom) throw fail('unreadable');
        return new TextDecoder('euc-kr').decode(b);
    }
}

function csvFirstColumn(text) {
    const all = readAllCsvRows(text);
    const out = [];
    for (let i = 1; i < all.length; i++) {
        if (all[i].every(c => c === '')) continue;
        out.push({ line: i + 1, sql: all[i][0] });
    }
    return out;
}

// RFC 4180. 따옴표는 칸 첫 글자일 때만 연다 — 칸 가운데의 따옴표(5'11", A"B)까지 열면 아래 행들이 한 칸에 빨려 들어가 사라진다.
function readAllCsvRows(s) {
    const all = [];
    let current = [], field = '', inside = false, quoteOpenedRow = 0, i = 0;
    const endField = () => { current.push(field); field = ''; };
    const endRow = () => { endField(); all.push(current); current = []; };
    while (i < s.length) {
        const ch = s[i++];
        if (inside) {
            if (ch !== '"') { field += ch; continue; }
            if (s[i] === '"') { field += '"'; i++; }
            else if (i >= s.length) { inside = false; endRow(); }
            else inside = false;            // 닫는 따옴표 — 뒤 글자는 따옴표 밖 글자로 다음 바퀴에서 읽는다
        } else if (ch === '"' && field === '') {
            inside = true;
            quoteOpenedRow = all.length + 1;
        } else if (ch === ',') {
            endField();
        } else if (ch === '\n' || ch === '\r') {
            if (ch === '\r' && s[i] === '\n') i++;
            endRow();
        } else {
            field += ch;
        }
    }
    // 닫히지 않은 따옴표는 그 뒤 전부를 한 칸으로 삼킨 것이다 — 잘린 행을 돌려주느니 거부한다.
    if (inside) throw fail('csvUnclosedQuote', { row: quoteOpenedRow });
    if (field !== '' || current.length) endRow();
    return all;
}

// ── XLSX ─────────────────────────────────────────────────────────

// 열지 못하면 전부 'unreadable' — 암호·DRM 이 걸린 xlsx 는 zip 이 아니라 여기서 걸린다(서버의 UNREADABLE_WORKBOOK).
async function xlsxFirstColumn(bytes) {
    let zip;
    try { zip = readZipDirectory(bytes); } catch (e) { throw fail('unreadable'); }
    const text = async name => {
        const entry = zip.get(name.toLowerCase());
        if (!entry) return null;
        try { return new TextDecoder().decode(await inflate(bytes, entry)); } catch (e) { throw fail('unreadable'); }
    };
    // POI getSheetAt(0) 처럼 workbook 이 적은 첫 <sheet> 다 — 파일 이름(sheet1.xml) 순서가 아니다.
    const rootRels = await text('_rels/.rels');
    const wbPath = (rootRels && relTargets(rootRels, '', t => /\/officeDocument$/.test(t))[0]) || 'xl/workbook.xml';
    const wbDir = wbPath.replace(/[^/]*$/, '');
    const workbook = await text(wbPath);
    const wbRels = await text(wbDir + '_rels/' + wbPath.slice(wbDir.length) + '.rels');
    const firstSheet = workbook && elements(workbook, 'sheet')[0];
    const rid = firstSheet && attr(firstSheet.attrs, '\\w+:id');
    const sheetPath = wbRels && rid && relTargets(wbRels, wbDir, null, rid)[0];
    const sheet = sheetPath && await text(sheetPath);
    if (!sheet) throw fail('unreadable');
    const sstPath = relTargets(wbRels, wbDir, t => /\/sharedStrings$/.test(t))[0];
    const sstXml = sstPath && await text(sstPath);
    const shared = sstXml ? elements(sstXml, 'si').map(si => richText(si.body)) : [];

    const out = [];
    let rowNum = 0;
    for (const row of elements(sheet, 'row')) {
        rowNum = Number(attr(row.attrs, 'r')) || rowNum + 1;
        if (rowNum < 2) continue;
        let col = -1;
        for (const c of elements(row.body, 'c')) {
            const ref = attr(c.attrs, 'r');
            col = ref ? columnIndex(ref) : col + 1;
            if (col === 0) { out.push({ line: rowNum, sql: cellText(c, shared) }); break; }
        }
    }
    return out;
}

// SpreadsheetParser#getCellValueAsString — 수식 칸은 저장된 마지막 계산값으로 읽고, 숫자는 Java (long) 처럼 0 쪽으로 끊는다.
function cellText(c, shared) {
    const v = elements(c.body, 'v')[0];
    const raw = v ? decodeXml(v.body) : null;
    switch (attr(c.attrs, 't')) {
        case 's': return raw == null ? '' : shared[Number(raw)] ?? '';
        case 'inlineStr': { const is = elements(c.body, 'is')[0]; return is ? richText(is.body) : ''; }
        case 'str': return raw == null ? '' : unescapeOoxml(raw);
        case 'b': return String(raw === '1');     // POI 는 "1" 만 참으로 읽는다
        case 'e': return '';
        // 값 없는 수식 칸은 POI 가 0.0 으로 읽는다 — 빈 칸으로 두면 서버가 올리던 "0" 이 빠진다.
        default: return raw != null ? javaLong(Number(raw)) : elements(c.body, 'f').length ? '0' : '';
    }
}

function javaLong(d) {
    if (Number.isNaN(d)) return '0';
    if (d >= 2 ** 63) return '9223372036854775807';
    if (d <= -(2 ** 63)) return '-9223372036854775808';
    return BigInt(Math.trunc(d)).toString();
}

// <si>·<is> 의 글 — <t> run 을 이어 붙인다. 후리가나(<rPh>)는 화면에 보이는 값이 아니라 뺀다.
function richText(body) {
    const noPhonetic = body.replace(/<(?:\w+:)?rPh\b[\s\S]*?<\/(?:\w+:)?rPh>/g, '');
    return unescapeOoxml(elements(noPhonetic, 't').map(t => decodeXml(t.body)).join(''));
}

function columnIndex(ref) {
    const letters = /^[A-Za-z]+/.exec(ref);
    if (!letters) return -1;
    let n = 0;
    for (const ch of letters[0].toUpperCase()) n = n * 26 + (ch.charCodeAt(0) - 64);
    return n - 1;
}

function elements(xml, name) {
    const re = new RegExp(`<(?:\\w+:)?${name}(\\s[^>]*?)?(?:/>|>([\\s\\S]*?)</(?:\\w+:)?${name}>)`, 'g');
    return [...xml.matchAll(re)].map(m => ({ attrs: m[1] || '', body: m[2] || '' }));
}

function attr(attrs, name) {
    const m = new RegExp(`(?:^|\\s)${name}\\s*=\\s*(?:"([^"]*)"|'([^']*)')`).exec(attrs);
    return m ? decodeXml(m[1] ?? m[2]) : null;
}

// rels 의 Target 은 그 part 의 폴더 기준 상대 경로이거나 '/' 로 시작하는 package 절대 경로다.
function relTargets(rels, baseDir, typeTest, id) {
    if (!rels) return [];
    return elements(rels, 'Relationship')
        .filter(r => (id == null || attr(r.attrs, 'Id') === id) && (!typeTest || typeTest(attr(r.attrs, 'Type') || '')))
        .map(r => resolvePath(baseDir, attr(r.attrs, 'Target') || ''));
}

function resolvePath(baseDir, target) {
    const parts = [];
    for (const p of (target.startsWith('/') ? target.slice(1) : baseDir + target).split('/')) {
        if (p === '..') parts.pop();
        else if (p !== '.' && p !== '') parts.push(p);
    }
    return parts.join('/');
}

function decodeXml(s) {
    return s.replace(/&(?:lt|gt|amp|quot|apos|#(\d+)|#x([0-9a-fA-F]+));/g, (m, dec, hex) =>
        dec ? String.fromCodePoint(Number(dec)) : hex ? String.fromCodePoint(parseInt(hex, 16))
            : { '&lt;': '<', '&gt;': '>', '&amp;': '&', '&quot;': '"', '&apos;': "'" }[m]);
}

// OOXML 은 XML 에 못 싣는 글자를 _xHHHH_ 로 적는다(_x000D_ = CR). POI 처럼 왼쪽부터 한 번만 푼다 — _x005F_ 가 '_' 자체의 escape 다.
const unescapeOoxml = s => s.replace(/_x([0-9A-Fa-f]{4})_/g, (m, h) => String.fromCharCode(parseInt(h, 16)));

// ── ZIP ──────────────────────────────────────────────────────────

// 이름(소문자 — OPC part 이름은 대소문자를 가리지 않는다) → { method, flags, size, offset }. 크기는 central directory 값을 믿는다 —
// local header 의 크기는 data descriptor 를 쓴 zip 에서 0 이다.
function readZipDirectory(b) {
    const dv = new DataView(b.buffer, b.byteOffset, b.byteLength);
    let eocd = -1;
    for (let p = b.length - 22; p >= 0 && p >= b.length - 22 - 0xFFFF; p--) {
        if (dv.getUint32(p, true) === 0x06054b50) { eocd = p; break; }
    }
    if (eocd < 0) throw new Error('no zip');
    const entries = new Map();
    let p = dv.getUint32(eocd + 16, true);
    for (let n = dv.getUint16(eocd + 10, true); n > 0; n--) {
        if (dv.getUint32(p, true) !== 0x02014b50) throw new Error('bad central entry');
        const nameLen = dv.getUint16(p + 28, true);
        const name = new TextDecoder().decode(b.subarray(p + 46, p + 46 + nameLen));
        entries.set(name.toLowerCase(), {
            flags: dv.getUint16(p + 8, true), method: dv.getUint16(p + 10, true),
            size: dv.getUint32(p + 20, true), offset: dv.getUint32(p + 42, true),
        });
        p += 46 + nameLen + dv.getUint16(p + 30, true) + dv.getUint16(p + 32, true);
    }
    return entries;
}

async function inflate(b, entry) {
    const dv = new DataView(b.buffer, b.byteOffset, b.byteLength);
    const local = entry.offset;
    if (entry.flags & 1 || dv.getUint32(local, true) !== 0x04034b50) throw new Error('encrypted or bad local header');
    const start = local + 30 + dv.getUint16(local + 26, true) + dv.getUint16(local + 28, true);
    const data = b.subarray(start, start + entry.size);
    if (data.length !== entry.size) throw new Error('truncated');
    if (entry.method === 0) return data;
    if (entry.method !== 8) throw new Error('method ' + entry.method);
    const stream = new Blob([data]).stream().pipeThrough(new DecompressionStream('deflate-raw'));
    return new Uint8Array(await new Response(stream).arrayBuffer());
}
