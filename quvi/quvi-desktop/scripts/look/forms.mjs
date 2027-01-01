// Writes a made-up paper (papers.mjs) in the forms an office uses, with nothing but Node: the parts of each that the reader of
// words looks at, not what a program would need to open it well. PDF is made of a Word file by LibreOffice (measure.mjs).
import { crc32, deflateRawSync, deflateSync } from "node:zlib";

const esc = (s) => String(s).replace(/[&<>"]/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;" })[c]);

function zip(parts) {
  const files = [];
  const list = [];
  let at = 0;
  for (const [name, content] of Object.entries(parts)) {
    const raw = Buffer.isBuffer(content) ? content : Buffer.from(content);
    const packed = deflateRawSync(raw);
    const n = Buffer.from(name);
    const common = Buffer.alloc(26);
    common.writeUInt16LE(20, 0);
    common.writeUInt16LE(0x800, 2);
    common.writeUInt16LE(8, 4);
    common.writeUInt32LE(0x5c21, 8);
    common.writeUInt32LE(crc32(raw), 10);
    common.writeUInt32LE(packed.length, 14);
    common.writeUInt32LE(raw.length, 18);
    common.writeUInt16LE(n.length, 22);
    files.push(Buffer.from("PK\x03\x04"), common, n, packed);
    const where = Buffer.alloc(14);
    where.writeUInt32LE(at, 10);
    list.push(Buffer.from("PK\x01\x02\x14\x00", "latin1"), common, where, n);
    at += 30 + n.length + packed.length;
  }
  const table = Buffer.concat(list);
  const end = Buffer.alloc(22);
  end.write("PK\x05\x06", "latin1");
  end.writeUInt16LE(Object.keys(parts).length, 8);
  end.writeUInt16LE(Object.keys(parts).length, 10);
  end.writeUInt32LE(table.length, 12);
  end.writeUInt32LE(at, 16);
  return Buffer.concat([...files, table, end]);
}

/** A grey picture, large on the page. */
function png() {
  const chunk = (type, data) => {
    const body = Buffer.concat([Buffer.from(type), data]);
    const [len, sum] = [Buffer.alloc(4), Buffer.alloc(4)];
    len.writeUInt32BE(data.length);
    sum.writeUInt32BE(crc32(body));
    return Buffer.concat([len, body, sum]);
  };
  const head = Buffer.alloc(13);
  head.writeUInt32BE(60, 0);
  head.writeUInt32BE(80, 4);
  head.set([8, 0, 0, 0, 0], 8);
  return Buffer.concat([Buffer.from("\x89PNG\r\n\x1a\n", "latin1"), chunk("IHDR", head), chunk("IDAT", deflateSync(Buffer.alloc(61 * 80, 0))), chunk("IEND", Buffer.alloc(0))]);
}

const TYPES = (over) =>
  `<?xml version="1.0" encoding="UTF-8"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Default Extension="png" ContentType="image/png"/>${over}</Types>`;
const RELS = (l) =>
  `<?xml version="1.0" encoding="UTF-8"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">${l.map(([id, type, to]) => `<Relationship Id="${id}" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/${type}" Target="${to}"/>`).join("")}</Relationships>`;

const label = (p) =>
  p.label
    ? { "docProps/custom.xml": `<Properties xmlns:vt="v">${[["Enabled", "true"], ["Name", p.label]].map(([k, v]) => `<property name="MSIP_Label_0a1b2c3d-1111-2222-3333-444455556666_${k}"><vt:lpwstr>${esc(v)}</vt:lpwstr></property>`).join("")}</Properties>` }
    : {};

/** Words cut where a program may cut them. */
const runs = (s, split) => (split && s.length > 6 ? [s.slice(0, 4), s.slice(4, 9), s.slice(9)] : [s]).filter((x) => x !== "");
const text = (c) => (typeof c === "object" ? String(c.number) : String(c));
const linesOf = (p) => p.lines ?? [];

export const WRITE = {
  docx(p) {
    const para = (s) => `<w:p>${runs(s, p.split).map((x) => `<w:r><w:t xml:space="preserve">${esc(x)}</w:t></w:r>`).join("")}</w:p>`;
    const cell = (c) => `<w:tc><w:tcPr><w:tcW w:w="2800" w:type="dxa"/></w:tcPr>${para(text(c))}</w:tc>`;
    const table = p.table ? `<w:tbl><w:tblPr><w:tblW w:w="0" w:type="auto"/></w:tblPr><w:tblGrid>${p.table[0].map(() => '<w:gridCol w:w="2800"/>').join("")}</w:tblGrid>${p.table.map((r) => `<w:tr>${r.map(cell).join("")}</w:tr>`).join("")}</w:tbl><w:p/>` : "";
    const picture = p.scan
      ? `<w:p><w:r><w:drawing><wp:inline><wp:extent cx="5400000" cy="7600000"/><wp:docPr id="1" name="p"/><a:graphic><a:graphicData uri="http://schemas.openxmlformats.org/drawingml/2006/picture"><pic:pic><pic:nvPicPr><pic:cNvPr id="1" name="p"/><pic:cNvPicPr/></pic:nvPicPr><pic:blipFill><a:blip r:embed="rId2"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill><pic:spPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="5400000" cy="7600000"/></a:xfrm><a:prstGeom prst="rect"><a:avLst/></a:prstGeom></pic:spPr></pic:pic></a:graphicData></a:graphic></wp:inline></w:drawing></w:r></w:p>`
      : "";
    const ns = 'xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" xmlns:wp="http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing" xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:pic="http://schemas.openxmlformats.org/drawingml/2006/picture"';
    return zip({
      "[Content_Types].xml": TYPES(
        `<Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>${p.head ? '<Override PartName="/word/header1.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.header+xml"/>' : ""}`,
      ),
      "_rels/.rels": RELS([["rId1", "officeDocument", "word/document.xml"]]),
      "word/_rels/document.xml.rels": RELS([...(p.head ? [["rId1", "header", "header1.xml"]] : []), ...(p.scan ? [["rId2", "image", "media/image1.png"]] : [])]),
      "word/document.xml": `<?xml version="1.0" encoding="UTF-8"?><w:document ${ns}><w:body>${linesOf(p).map(para).join("")}${table}${picture}<w:sectPr>${p.head ? '<w:headerReference w:type="default" r:id="rId1"/>' : ""}<w:pgSz w:w="11906" w:h="16838"/><w:pgMar w:top="1440" w:right="1000" w:bottom="1440" w:left="1000" w:header="700" w:footer="700" w:gutter="0"/></w:sectPr></w:body></w:document>`,
      ...(p.head ? { "word/header1.xml": `<?xml version="1.0" encoding="UTF-8"?><w:hdr ${ns}>${para(p.head)}</w:hdr>` } : {}),
      ...(p.scan ? { "word/media/image1.png": png() } : {}),
      ...(p.inside ? { "word/embeddings/Microsoft_Excel_Sheet.xlsx": WRITE.xlsx(p.inside) } : {}),
      ...label(p),
    });
  },
  xlsx(p) {
    const shared = [];
    const at = (r, c) => `${String.fromCharCode(65 + c)}${r + 1}`;
    const cell = (v, r, c) => {
      if (typeof v === "object") return `<c r="${at(r, c)}"${p.pattern ? ' s="1"' : ""}><v>${v.number}</v></c>`;
      return `<c r="${at(r, c)}" t="s"><v>${shared.push(v) - 1}</v></c>`;
    };
    const rows = [...linesOf(p).map((l) => [l]), ...(p.table ?? [])];
    const sheet = `<worksheet><sheetData>${rows.map((r, i) => `<row r="${i + 1}">${r.map((v, c) => cell(v, i, c)).join("")}</row>`).join("")}</sheetData>${p.head ? `<headerFooter><oddHeader>&amp;R${esc(p.head)}</oddHeader></headerFooter>` : ""}</worksheet>`;
    return zip({
      "xl/workbook.xml": '<workbook><sheets><sheet name="Sheet1" sheetId="1"/></sheets></workbook>',
      "xl/styles.xml": '<styleSheet><numFmts><numFmt numFmtId="176" formatCode="000000\\-0000000"/></numFmts><cellXfs><xf numFmtId="0"/><xf numFmtId="176"/></cellXfs></styleSheet>',
      "xl/worksheets/sheet1.xml": sheet,
      "xl/sharedStrings.xml": `<sst>${shared.map((s) => `<si>${runs(s, p.split).map((x) => `<r><t>${esc(x)}</t></r>`).join("")}</si>`).join("")}</sst>`,
      ...label(p),
    });
  },
  pptx(p) {
    const para = (s) => `<a:p>${runs(s, p.split).map((x) => `<a:r><a:t>${esc(x)}</a:t></a:r>`).join("")}</a:p>`;
    const table = p.table ? `<a:tbl>${p.table.map((r) => `<a:tr>${r.map((c) => `<a:tc><a:txBody>${para(text(c))}</a:txBody></a:tc>`).join("")}</a:tr>`).join("")}</a:tbl>` : "";
    return zip({
      "ppt/presentation.xml": "<p:presentation xmlns:p='p'/>",
      "ppt/slides/slide1.xml": `<p:sld xmlns:p="p" xmlns:a="a">${[...(p.head ? [p.head] : []), ...linesOf(p)].map((l) => `<p:sp><p:txBody>${para(l)}</p:txBody></p:sp>`).join("")}${table}</p:sld>`,
      ...(p.scan ? { "ppt/media/image1.png": png() } : {}),
      ...(p.inside ? { "ppt/embeddings/Microsoft_Excel_Sheet.xlsx": WRITE.xlsx(p.inside) } : {}),
      ...label(p),
    });
  },
  hwpx(p) {
    const para = (s) => `<hp:p>${runs(s, p.split).map((x) => `<hp:run><hp:t>${esc(x)}</hp:t></hp:run>`).join("")}</hp:p>`;
    const table = p.table ? `<hp:p><hp:run><hp:tbl>${p.table.map((r) => `<hp:tr>${r.map((c) => `<hp:tc><hp:subList>${para(text(c))}</hp:subList></hp:tc>`).join("")}</hp:tr>`).join("")}</hp:tbl></hp:run></hp:p>` : "";
    return zip({
      mimetype: "application/hwp+zip",
      "Contents/section0.xml": `<hs:sec xmlns:hs="s" xmlns:hp="p">${p.head ? `<hp:p><hp:run><hp:ctrl><hp:header><hp:subList>${para(p.head)}</hp:subList></hp:header></hp:ctrl></hp:run></hp:p>` : ""}${linesOf(p).map(para).join("")}${table}</hs:sec>`,
      ...(p.scan ? { "BinData/image1.png": png() } : {}),
    });
  },
  txt(p) {
    return Buffer.from([p.head, ...linesOf(p), ...(p.table ?? []).map((r) => r.map(text).join("\t"))].filter((l) => l !== undefined).join("\r\n"), "utf16le");
  },
  csv(p) {
    return Buffer.from("\ufeff" + [p.head, ...linesOf(p), ...(p.table ?? []).map((r) => r.map((c) => (/,/.test(text(c)) ? `"${text(c)}"` : text(c))).join(","))].filter((l) => l !== undefined).join("\r\n"));
  },
};
