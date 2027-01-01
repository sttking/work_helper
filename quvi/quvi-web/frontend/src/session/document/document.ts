import { t } from '../../i18n';
import { formatSize } from '../../components/AttachmentChip';
import { ApiError, CanvasError, failure } from '../api';
import { PHONE } from '../../shell/workPane';
import { MAX_PICTURE_BYTES, MAX_PICTURE_PIXELS, mayBePicture, pictureFacts } from '../picture';
import { drawHeic, isHeic } from './heicPicture';
import { hasPictures, mayBeMedia, mediaOf } from './media';
import { HEAD_RANGE, partedOr, type PartedFile } from './partedFile';
import { readText, sheetOfCsv, type PlainText } from './plainFile';
import { isWhiteboard, parseBoard } from './boardMerge';

/** 내려받지 않고 보는 파일 — 대화와 방의 파일을 화면이 그릴 모양으로. */

/** 에이전트가 만들고 있는 페이지인가 — Canvas 가 이 화면에 말을 걸 수 있는 frame 에 그리고, 앱으로 저장할 수 있다. */
export const isCanvasPage = (name: string): boolean => /^outputs\/.+\.html?$/i.test(name);

/** 한 파일을 읽는 세 길 — 어느 것이든 보는 사람의 권한으로 읽는다. */
export interface FileReads {
  /** 파일 그대로. */
  content: () => Promise<Response>;
  /** 서버가 볼 모양으로 바꾼 문서. `range` 는 HTTP Range — 파일 그대로인 PDF 만 나눠 온다. */
  preview: (range?: string) => Promise<Response>;
  /** HTML 을 가둔 frame 의 주소 — 한 번만 열린다. `leftOut` 은 너무 커서 페이지에 싣지 못한 곁 파일의 수. */
  frame: () => Promise<{ path: string; leftOut?: number }>;
}

// 값이 기본값이면 오지 않는다.
export interface CellStyle {
  bold?: boolean;
  italic?: boolean;
  underline?: boolean;
  strike?: boolean;
  wrap?: boolean;
  align?: 'center' | 'right';
  color?: string;
  fill?: string;
}

export interface SheetRow {
  /** 시트의 행 번호(1부터) — 빈 행은 오지 않는다. */
  n: number;
  hidden?: boolean;
  /** `at` 은 열의 자리(0부터), `style` 은 `styles` 의 자리. */
  cells?: { at?: number; text: string; style?: number }[];
}

export interface Sheet {
  name: string;
  /** `width` 는 글자 수. */
  columns?: { at?: number; width?: number; hidden?: boolean }[];
  rows?: SheetRow[];
  /** [첫 행(1부터), 첫 열(0부터), 행 수, 열 수] */
  merges?: [number, number, number, number][];
  more?: boolean;
  drawings?: boolean;
  formulas?: boolean;
}

export type Shown =
  /** `missingFonts` 는 문서가 부르는데 서버에 없어 다른 글꼴로 그린 것. */
  | { kind: 'pdf'; bytes: Uint8Array | PartedFile; missingFonts?: string[] }
  /** 한글 문서(.hwp·.hwpx) — 화면이 직접 연다. */
  | { kind: 'hangul'; bytes: Uint8Array }
  /** 문서에서 글만 뽑은 것. */
  | { kind: 'text'; text: string; cut?: boolean }
  /** 본디 글인 파일. */
  | { kind: 'plain'; text: string; cut: boolean }
  | { kind: 'markdown'; text: string; cut: boolean }
  | { kind: 'picture'; blob: Blob; reduced?: boolean }
  /** 동영상이나 소리 — 어느 쪽인지는 `blob.type`. `moving` 은 그 안에 움직이는 그림이 있다고 파일이 말하는 것. */
  | { kind: 'media'; blob: Blob; moving: boolean }
  /** 갇힌 frame 에 그리는 페이지 — HTML 이거나, 서버가 페이지로 만든 메일. */
  | { kind: 'page'; path: string; leftOut?: number }
  /** 묶음 파일의 차례. `files` 는 든 파일의 수 — `entries` 는 앞의 것만일 수 있다. */
  | { kind: 'archive'; entries: { name: string; size?: number }[]; files: number; locked: boolean }
  /** `version` 은 저장할 때 서버에 돌려주는 값 — 말하지 않는 서버면 ''. */
  | { kind: 'whiteboard'; board: { text: string; version: string } }
  /** `source` 는 CSV·TSV 의 글 그대로. */
  | { kind: 'sheets'; sheets: Sheet[]; styles: CellStyle[]; source?: PlainText };

/** 파일을 보일 수 없다 — `message` 가 사람에게 하는 말이다. */
export class Unshowable extends Error {}

const REASONS = {
  'preview.locked': 'document.locked',
  'preview.broken': 'document.broken',
  'preview.tooHeavy': 'document.tooHeavy',
  'preview.unavailable': 'document.unavailable',
  'preview.busy': 'document.busy',
  'file.notFound': 'document.gone',
  'room.notFound': 'document.gone',
  'session.notFound': 'document.gone',
  'auth.forbidden': 'document.forbidden',
  'canvas.busy': 'document.busy',
  'canvas.tooLarge': 'document.tooHeavy',
} as const;

const BY_STATUS: Record<number, 'document.gone' | 'document.forbidden' | 'document.busy' | 'document.tooHeavy'> = {
  403: 'document.forbidden', 404: 'document.gone', 413: 'document.tooHeavy', 429: 'document.busy',
};

export const locked = () => new Unshowable(t('document.locked'));
export const broken = () => new Unshowable(t('document.broken'));
export const tooHeavy = () => new Unshowable(t('document.tooHeavy'));
export const unavailable = () => new Unshowable(t('document.unavailable'));
export const noViewer = () => new Unshowable(t('document.noViewer'));
export const noPlayer = () => new Unshowable(t('document.noPlayer'));

function reasonOf(e: ApiError, maxBytes: unknown): Unshowable {
  if (e.code === 'preview.tooLarge') {
    return new Unshowable(t('document.tooLarge', { limit: formatSize(typeof maxBytes === 'number' ? maxBytes : undefined) }));
  }
  return new Unshowable(t(REASONS[e.code as keyof typeof REASONS] ?? 'document.failed'));
}

/** 읽지 못한 까닭을 사람에게 하는 말로. */
export function whyNot(e: unknown): string {
  if (e instanceof Unshowable) return e.message;
  if (e instanceof ApiError) return reasonOf(e, undefined).message;
  return t(e instanceof CanvasError ? BY_STATUS[e.status] ?? 'document.failed' : 'document.failed');
}

// 문서는 풀면 몇 배가 된다 — 이보다 크면 휴대폰의 탭이 버티지 못한다. PC 는 여는 시간의 상한(`hangulDocument.ts`)만 있다.
const MAX_PHONE_HANGUL_BYTES = 50 * 1024 * 1024;

/** 통째로 읽어야 그릴 수 있는 파일이 `limit` 을 넘으면 받지 않는다. */
function refuseOver(limit: number, res: Response): void {
  if (Number(res.headers.get('Content-Length') ?? 0) <= limit) return;
  void res.body?.cancel().catch(() => undefined);
  throw new Unshowable(t('document.tooLarge', { limit: formatSize(limit) }));
}

async function maxBytesOf(res: Response): Promise<unknown> {
  const said = (await res.json().catch(() => ({}))) as { details?: { maxBytes?: unknown } | null };
  return said.details?.maxBytes;
}

async function readPreviewed(preview: FileReads['preview'], name: string): Promise<Shown> {
  const res = await preview(/\.pdf$/i.test(name) ? HEAD_RANGE : undefined);
  if (!res.ok) {
    throw reasonOf(await failure(res.clone()), await maxBytesOf(res));
  }
  if ((res.headers.get('Content-Type') ?? '').startsWith('application/pdf')) {
    const fonts = res.headers.get('X-Quring-Missing-Fonts');
    return { kind: 'pdf', bytes: await partedOr(res, preview), missingFonts: fonts?.split(',').map(decodeURIComponent) };
  }
  return (await res.json()) as Shown;
}

/** 그림 — 이 화면이 펼치기에 크면 서버가 줄인 사본을 받는다. */
async function readPicture(res: Response, preview: FileReads['preview']): Promise<Shown> {
  if (Number(res.headers.get('Content-Length') ?? 0) > MAX_PICTURE_BYTES) {
    void res.body?.cancel().catch(() => undefined);
  } else {
    const bytes = new Uint8Array(await res.arrayBuffer());
    const facts = pictureFacts(bytes);
    if (facts === null || facts.width * facts.height === 0) throw noViewer();
    if (facts.width * facts.height <= MAX_PICTURE_PIXELS) return { kind: 'picture', blob: new Blob([bytes], { type: facts.type }) };
  }
  const made = await preview();
  if (!made.ok) throw reasonOf(await failure(made.clone()), await maxBytesOf(made));
  const bytes = new Uint8Array(await made.arrayBuffer());
  const facts = pictureFacts(bytes);
  if (facts === null) throw noViewer();
  return { kind: 'picture', blob: new Blob([bytes], { type: facts.type }), reduced: true };
}

/**
 * 파일을 그릴 모양으로 읽는다. 이름은 어떻게 그릴지만 정하고, 글인지는 바이트가 정한다 — 이름을 모르는 파일도 글이면 보인다.
 *
 * @throws 보일 수 없다 — 까닭은 `whyNot`
 */
export async function readShown(name: string, reads: FileReads): Promise<Shown> {
  if (/\.(pdf|docx?|rtf|pptx?|xlsx|xls|zip)$/i.test(name)) return readPreviewed(reads.preview, name);
  if (/\.(html?|eml|msg)$/i.test(name)) {
    return { kind: 'page', ...await reads.frame() };
  }
  const res = await reads.content();
  if (!res.ok) throw await failure(res);
  if (/\.hwpx?$/i.test(name)) {
    if (typeof window.matchMedia === 'function' && window.matchMedia(PHONE).matches) refuseOver(MAX_PHONE_HANGUL_BYTES, res);
    return { kind: 'hangul', bytes: new Uint8Array(await res.arrayBuffer()) };
  }
  if (isWhiteboard(name)) {
    const text = await res.text();
    if (parseBoard(text) === null) throw broken();
    return { kind: 'whiteboard', board: { text, version: res.headers.get('X-Quring-File-Version') ?? '' } };
  }
  if (isHeic(name)) return { kind: 'picture', ...await drawHeic(await res.arrayBuffer()) };
  if (mayBePicture(name)) return readPicture(res, reads.preview);
  if (mayBeMedia(name)) {
    const blob = await mediaOf(res);
    if (blob === null) throw noPlayer();
    return { kind: 'media', blob, moving: await hasPictures(blob) };
  }
  const read = await readText(res);
  if (read === null) throw noViewer();
  if (/\.(csv|tsv)$/i.test(name)) return { kind: 'sheets', sheets: [sheetOfCsv(read, /\.tsv$/i.test(name))], styles: [], source: read };
  return { kind: /\.(md|markdown)$/i.test(name) ? 'markdown' : 'plain', ...read };
}
