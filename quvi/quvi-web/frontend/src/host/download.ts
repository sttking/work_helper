import { authFetch } from '../auth/token';
import { isJpeg, isObj, isPackageOf, isPdf, isPng, isStep, isStl, isWebp, isZip } from './fileContent';

/** One file an app asked its host to save (MCP Apps `ui/download-file`), as the host will save it. */
export interface AppFile {
  /** Already made safe by {@link safeFileName}. */
  name: string;
  mimeType: string;
  /** The content the app gave as text; absent when it gave base64. */
  text?: string;
  /** The content the app gave as base64, decoded; absent when it gave text. */
  data?: Uint8Array;
  bytes: number;
}

export const MAX_FILE_BYTES = 20 * 1024 * 1024;

const PPTX = 'application/vnd.openxmlformats-officedocument.presentationml.presentation';
const XLSX = 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet';
const DOCX = 'application/vnd.openxmlformats-officedocument.wordprocessingml.document';

// Files that are opened, not run: text, the single-file HTML a report makes (a sealed document that calls nothing outside),
// documents without macros, pictures and 3D models. SVG, scripts, archives and executables are not saved.
export const FILE_TYPES: Readonly<Record<string, string>> = {
  'application/json': 'json',
  'text/csv': 'csv',
  'text/plain': 'txt',
  'text/html': 'html',
  [PPTX]: 'pptx',
  [XLSX]: 'xlsx',
  [DOCX]: 'docx',
  'application/pdf': 'pdf',
  'image/png': 'png',
  'image/jpeg': 'jpg',
  'model/stl': 'stl',
  'model/step': 'step',
  'model/3mf': '3mf',
  'model/obj': 'obj',
};

// Names in wide use from before the registered one, or beside it. The file is checked, saved and recorded as the registered type.
// `application/octet-stream` is not here: it names no type, so there would be nothing to check the bytes against.
const TYPE_ALIASES: Readonly<Record<string, string>> = {
  'image/jpg': 'image/jpeg',
  'application/sla': 'model/stl',
  'application/vnd.ms-pki.stl': 'model/stl',
  'application/step': 'model/step',
  'application/vnd.ms-package.3dmanufacturing-3dmodel+xml': 'model/3mf',
};

/** Other extensions of the same type, kept when the app's name ends in one. */
const OTHER_EXTENSIONS: Readonly<Record<string, readonly string[]>> = { jpg: ['jpeg'], step: ['stp'] };

/** What a page open in the Canvas may save into its conversation: pictures and text the conversation takes as attachments. */
export const CANVAS_FILE_TYPES: Readonly<Record<string, string>> = {
  'image/png': 'png',
  'image/jpeg': 'jpg',
  'image/webp': 'webp',
  'application/json': 'json',
  'text/csv': 'csv',
  'text/plain': 'txt',
  'text/markdown': 'md',
};

/**
 * The types whose bytes decide, not the type the app wrote. `text`: may be given as text as well as base64 — an STL is either, and
 * what writes a STEP or an OBJ often hands over bytes.
 */
const CHECKED_TYPES: Readonly<Record<string, { is: (data: Uint8Array) => boolean; name: string; text?: true }>> = {
  [PPTX]: { is: isZip, name: 'a PowerPoint presentation' },
  // Some writers number the main part: `word/document2.xml`.
  [XLSX]: { is: isPackageOf(/^xl\/workbook\d*\.xml$/), name: 'an Excel workbook without macros' },
  [DOCX]: { is: isPackageOf(/^word\/document\d*\.xml$/), name: 'a Word document without macros' },
  'application/pdf': { is: isPdf, name: 'a PDF document' },
  'image/png': { is: isPng, name: 'a PNG image' },
  'image/jpeg': { is: isJpeg, name: 'a JPEG image' },
  'image/webp': { is: isWebp, name: 'a WebP image' },
  'model/stl': { is: isStl, name: 'an STL model', text: true },
  'model/step': { is: isStep, name: 'a STEP model', text: true },
  'model/3mf': { is: isPackageOf(/^3d\/[^/]+\.model$/), name: 'a 3MF model' },
  'model/obj': { is: isObj, name: 'an OBJ model', text: true },
};

const MAX_NAME_CHARS = 120;
// Control and invisible format characters (a right-to-left override can show `txt.exe` as `exe.txt`), and what a file system refuses.
const UNSAFE_CHARS = /[\p{Cc}\p{Cf}<>:"/\\|?*]+/gu;
const DEVICE_NAME = /^(con|prn|aux|nul|com[1-9]|lpt[1-9])(\.|$)/i;

/**
 * The name the host saves under: the last segment of the address the app gave, with nothing a file system reads as a path, a
 * device or a hidden file, ending in an extension of the type it is saved as: the app's own when it is one, else `extension`.
 */
export function safeFileName(uri: string, extension: string): string {
  const path = uri.replace(/[?#].*$/s, '');
  let name = path.slice(path.lastIndexOf('/') + 1);
  try {
    name = decodeURIComponent(name);
  } catch {
    // a broken escape stays as written
  }
  name = name.replace(UNSAFE_CHARS, '-').replace(/\s+/g, ' ').replace(/^[\s.-]+|[\s.]+$/g, '');
  if (DEVICE_NAME.test(name)) name = `_${name}`;
  const given = [extension, ...(OTHER_EXTENSIONS[extension] ?? [])].find((one) => name.toLowerCase().endsWith(`.${one}`));
  const suffix = `.${given ?? extension}`;
  if (given) name = name.slice(0, -suffix.length);
  name = name.slice(0, MAX_NAME_CHARS - suffix.length).replace(/[\s.]+$/, '');
  return `${name || 'download'}${suffix}`;
}

/** Reads a `ui/download-file` request: the file, or why it is refused. `types`: what this host saves, type to extension. */
export function readAppFile(params: unknown, types: Readonly<Record<string, string>> = FILE_TYPES): AppFile | { refused: string } {
  const contents = (params as { contents?: unknown } | null | undefined)?.contents;
  if (!Array.isArray(contents) || contents.length !== 1) return { refused: 'ui/download-file takes exactly one file' };
  const item = contents[0] as { type?: unknown; resource?: { uri?: unknown; mimeType?: unknown; text?: unknown; blob?: unknown } } | null;
  const resource = item?.type === 'resource' ? item.resource : undefined;
  if (!resource || typeof resource.uri !== 'string') return { refused: 'Only a file given inline can be saved' };
  const written = typeof resource.mimeType === 'string' ? resource.mimeType.split(';')[0].trim().toLowerCase() : '';
  const mimeType = Object.hasOwn(TYPE_ALIASES, written) ? TYPE_ALIASES[written] : written;
  const extension = Object.hasOwn(types, mimeType) ? types[mimeType] : undefined;
  if (extension === undefined) return { refused: `A file of this type cannot be saved: ${mimeType || 'none given'}` };
  const name = safeFileName(resource.uri, extension);
  const checked = CHECKED_TYPES[mimeType];
  if (checked && !(checked.text && typeof resource.text === 'string')) {
    if (typeof resource.blob !== 'string') return { refused: 'A file of this type is given inline as base64' };
    // Four base64 characters are three bytes, so this spares decoding something already too large.
    if (Math.floor((resource.blob.length * 3) / 4) > MAX_FILE_BYTES + 3) return { refused: 'The file is larger than the host saves' };
    const data = decodeBase64(resource.blob);
    if (data === null) return { refused: 'The file is not valid base64' };
    if (data.length > MAX_FILE_BYTES) return { refused: 'The file is larger than the host saves' };
    if (!checked.is(data)) return { refused: `The file is not ${checked.name}` };
    return { name, mimeType, data, bytes: data.length };
  }
  if (typeof resource.text !== 'string') return { refused: 'A file of this type is given inline as text' };
  // A string is never shorter in UTF-8 than in UTF-16 code units, so this spares encoding something already too large.
  if (resource.text.length > MAX_FILE_BYTES) return { refused: 'The file is larger than the host saves' };
  const encoded = new TextEncoder().encode(resource.text);
  if (encoded.length > MAX_FILE_BYTES) return { refused: 'The file is larger than the host saves' };
  if (checked && !checked.is(encoded)) return { refused: `The file is not ${checked.name}` };
  return { name, mimeType, text: resource.text, bytes: encoded.length };
}

function decodeBase64(value: string): Uint8Array | null {
  try {
    const binary = atob(value);
    return Uint8Array.from(binary, (ch) => ch.charCodeAt(0));
  } catch {
    return null;
  }
}

/** Records, as the signed-in person, that the host saved a file for this app (contract `web-agent.app-file-save-request`). */
export async function recordFileSave(appId: string, file: Pick<AppFile, 'mimeType' | 'bytes'>): Promise<void> {
  const res = await authFetch(`/api/apps/${encodeURIComponent(appId)}/file-saves`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ mimeType: file.mimeType, bytes: file.bytes }),
  });
  if (!res.ok) throw new Error(`HTTP ${res.status}`);
}

export function saveBlob(file: AppFile): void {
  const url = URL.createObjectURL(new Blob([file.data ? new Uint8Array(file.data) : (file.text ?? '')], { type: file.mimeType }));
  const link = document.createElement('a');
  link.href = url;
  link.download = file.name;
  link.click();
  setTimeout(() => URL.revokeObjectURL(url), 0);
}

export type SaveOutcome = 'saved' | 'declined';

/**
 * Saves one app file in the person's browser: only once the person approves it in the console's own dialog, and only once the
 * save is recorded. Throws when it cannot record — nothing is saved then.
 */
export async function saveAppFile(appId: string, file: AppFile, ask: (file: AppFile) => Promise<boolean>,
  save: (file: AppFile) => void = saveBlob): Promise<SaveOutcome> {
  if (!(await ask(file))) return 'declined';
  await recordFileSave(appId, file);
  save(file);
  return 'saved';
}
