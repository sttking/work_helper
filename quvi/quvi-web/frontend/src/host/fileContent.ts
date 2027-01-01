/**
 * What a file's own bytes say it is. An app names the type of the file it hands over; these decide whether that is true.
 */

const startsWith = (data: Uint8Array, bytes: number[], at = 0) => bytes.every((byte, i) => data[at + i] === byte);

/** `PK\x03\x04`: a ZIP package begins with its first file, so nothing (a program, say) stands before it. */
export const isZip = (data: Uint8Array) => startsWith(data, [0x50, 0x4b, 0x03, 0x04]);
export const isPng = (data: Uint8Array) => startsWith(data, [0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]);
export const isJpeg = (data: Uint8Array) => startsWith(data, [0xff, 0xd8, 0xff]);
/** `RIFF` <size> `WEBP` */
export const isWebp = (data: Uint8Array) => startsWith(data, [0x52, 0x49, 0x46, 0x46]) && startsWith(data, [0x57, 0x45, 0x42, 0x50], 8);
/** `%PDF-` */
export const isPdf = (data: Uint8Array) => startsWith(data, [0x25, 0x50, 0x44, 0x46, 0x2d]);

const END_BYTES = 22;
const ENTRY_BYTES = 46;

/**
 * The names a ZIP's directory lists, in lower case, or null when the bytes are not one whole ZIP. The directory must end where
 * the closing record begins and that record must end the file: a gap or a tail is content no reader of the package would show.
 */
function zipNames(data: Uint8Array): string[] | null {
  if (!isZip(data)) return null;
  const view = new DataView(data.buffer, data.byteOffset, data.byteLength);
  let end = data.length - END_BYTES;
  const first = Math.max(0, end - 0xffff);
  while (end >= first && !(view.getUint32(end, true) === 0x06054b50 && end + END_BYTES + view.getUint16(end + 20, true) === data.length)) end--;
  if (end < first) return null;
  let at = view.getUint32(end + 16, true);
  if (at + view.getUint32(end + 12, true) !== end) return null;
  const names: string[] = [];
  while (at < end) {
    if (at + ENTRY_BYTES > end || view.getUint32(at, true) !== 0x02014b50) return null;
    const nameEnd = at + ENTRY_BYTES + view.getUint16(at + 28, true);
    if (nameEnd > end) return null;
    names.push(new TextDecoder().decode(data.subarray(at + ENTRY_BYTES, nameEnd)).replace(/\\/g, '/').replace(/^\/+/, '').toLowerCase());
    at = nameEnd + view.getUint16(at + 30, true) + view.getUint16(at + 32, true);
  }
  return at === end && names.length === view.getUint16(end + 10, true) ? names : null;
}

// VBA, and the macro sheets Excel had before it.
const MACRO = /(^|\/)(vbaproject\.bin$|macrosheets\/)/;

/** A package (Office document, 3MF) that holds the part its type is about, `main`, and no macro. `main` is met in lower case. */
export function isPackageOf(main: RegExp): (data: Uint8Array) => boolean {
  return (data) => {
    const names = zipNames(data);
    return names !== null && names.includes('[content_types].xml') && names.some((name) => main.test(name)) && !names.some((name) => MACRO.test(name));
  };
}

// Windows, Linux and macOS programs (the last in both byte orders, and for several processors at once), and a script that names
// its interpreter. A binary STL begins with 80 bytes of anything, and an OBJ may begin with any comment.
const PROGRAMS = [[0x4d, 0x5a], [0x7f, 0x45, 0x4c, 0x46], [0xfe, 0xed, 0xfa, 0xce], [0xfe, 0xed, 0xfa, 0xcf], [0xce, 0xfa, 0xed, 0xfe],
  [0xcf, 0xfa, 0xed, 0xfe], [0xca, 0xfe, 0xba, 0xbe], [0x23, 0x21]];
const isProgram = (data: Uint8Array) => PROGRAMS.some((bytes) => startsWith(data, bytes));

/** The bytes as text, or null when a control character no text file holds is among them. */
function textOf(data: Uint8Array): string | null {
  for (const byte of data) if (byte < 0x20 && (byte < 0x09 || byte > 0x0d)) return null;
  return new TextDecoder().decode(data);
}

const isTextLike = (data: Uint8Array, ...patterns: RegExp[]) => {
  const text = isProgram(data) ? null : textOf(data);
  return text !== null && patterns.every((pattern) => pattern.test(text));
};

/** Binary: 80 free bytes, the number of triangles, 50 bytes for each and nothing after. Text: `solid` … `endsolid`. */
export function isStl(data: Uint8Array): boolean {
  if (data.length >= 84 && !isProgram(data)) {
    const triangles = new DataView(data.buffer, data.byteOffset, data.byteLength).getUint32(80, true);
    if (84 + triangles * 50 === data.length) return true;
  }
  // `[ \t]`, not `\s`, where every line is tried: `\s` runs on over blank lines, and megabytes of them would hold the screen.
  return isTextLike(data, /^\s*solid\b/i, /^[ \t]*endsolid\b/im);
}

/** The exchange structure of ISO 10303-21, which opens with its own name. */
export const isStep = (data: Uint8Array) => isTextLike(data, /^\s*ISO-10303-21\s*;/);

/** Wavefront OBJ has no opening mark: it is text that places at least one vertex. */
export const isObj = (data: Uint8Array) => isTextLike(data, /^[ \t]*v[ \t]+[-+.\d]/m);
