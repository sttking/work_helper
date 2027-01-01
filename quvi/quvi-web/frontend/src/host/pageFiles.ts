import { useCallback, useEffect, useRef, useState } from 'react';
import { authFetch } from '../auth/token';
import { confirmDialog } from '../components/ConfirmDialog';
import { formatSize } from '../components/AttachmentChip';
import type { MenuItem } from '../components/Menu';
import { showAlert } from '../components/Toast';
import { currentLang, t } from '../i18n';
import { zoomOf } from '../screen/size';
import { useTheme } from '../theme';
import type { AppTool, AppTools } from './appTools';
import { readAppFile, type AppFile, type SaveOutcome } from './download';
import type { PageAnswer } from './pageAnswers';
import type { CallToolResult } from './session';
import { toToolResult, type CallAnswer } from './tools';

// The page the console shows - a saved app, or a draft in the Canvas - as a file. The person picks what goes in on the page itself, with the
// script the console puts ahead of it (apps/_kit/page-files.js). A PDF the page draws itself; the others the console makes as the person. It
// asks before it saves any.

export const PAGE_FORMATS = ['pptx', 'pdf', 'html'] as const;
export type PageFormat = (typeof PAGE_FORMATS)[number];

const FORMATS_KEPT_MS = 60_000;
let formatsRead: { at: number; formats: Promise<PageFormat[]> } | null = null;

/** What the signed-in person can be given a page in; empty when that could not be read. */
function readFormats(): Promise<PageFormat[]> {
  if (formatsRead && Date.now() - formatsRead.at < FORMATS_KEPT_MS) return formatsRead.formats;
  const formats = authFetch('/api/page-files/formats').then(async (res) => {
    const told = res.ok ? ((await res.json()) as { formats?: unknown }).formats : [];
    return PAGE_FORMATS.filter((format) => Array.isArray(told) && told.includes(format));
  }).catch(() => []);
  formatsRead = { at: Date.now(), formats };
  return formats;
}

export function forgetFormats(): void {
  formatsRead = null;
}

async function callPageFile(app: string | undefined, name: string, args: Record<string, unknown>): Promise<CallToolResult> {
  const res = await authFetch('/api/page-files/calls', {
    method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ ...(app === undefined ? {} : { app }), name, arguments: args }),
  });
  if (!res.ok) throw new Error(`HTTP ${res.status}`);
  return toToolResult((await res.json()) as CallAnswer);
}

/** The words and the value of an answer, as the page's own script reads them. */
function readOf(result: CallToolResult): { failed: boolean; text: string; data: unknown } {
  const text = result.content.map((c) => c.text).join('\n');
  if (result.structuredContent !== undefined) return { failed: result.isError, text, data: result.structuredContent };
  try {
    return { failed: result.isError, text, data: JSON.parse(text) };
  } catch {
    return { failed: result.isError, text, data: null };
  }
}

function fileOf(result: CallToolResult): { name?: string; text?: string } {
  const body = readOf(result).data as { data?: { file?: object }; file?: object } | null;
  return body?.data?.file ?? body?.file ?? {};
}

/** The part of the frame's document that is on the person's screen. An app's frame is as tall as its page, and its place scrolls. */
export function sightOf(frame: HTMLElement): { top: number; height: number } {
  const at = frame.getBoundingClientRect();
  let top = Math.max(at.top, 0);
  let bottom = Math.min(at.bottom, window.innerHeight);
  for (let around = frame.parentElement; around; around = around.parentElement) {
    if (getComputedStyle(around).overflowY === 'visible') continue;
    const box = around.getBoundingClientRect();
    top = Math.max(top, box.top);
    bottom = Math.min(bottom, box.bottom);
  }
  const zoom = zoomOf(frame);
  return { top: (top - at.top) / zoom, height: Math.max(0, bottom - top) / zoom };
}

export interface PageFilesOptions {
  /** The app it is; absent for a draft. */
  app?: string;
  title: string;
  /** A draft's own document. Of an app the server has it. */
  html?: () => string | null;
  /** What the page read since it was drawn. */
  answers: () => PageAnswer[];
  /** The app's own file at this address, as a `data:` address; null when it is not one. Absent for a draft, which has none beside it. */
  read?: (url: string) => Promise<string | null>;
  /** Asks the person, and saves. Tells them itself when it could not. */
  save: (file: AppFile) => Promise<SaveOutcome>;
}

type FromPage = { own?: boolean; done?: number; ask?: number; error?: string; slides?: number; pages?: number; datasets?: Record<string, unknown>;
  call?: { name: string; arguments: Record<string, unknown> }; read?: string; save?: unknown };

const MAKE_MS = 20_000;

/** One document of a page. A new document needs a new one. */
export class PageFiles {
  private readonly port: MessagePort;
  private readonly made = new Map<number, { resolve: (told: FromPage) => void; reject: (e: Error) => void }>();
  private next = 1;
  private saving = false;

  constructor(private readonly frame: HTMLIFrameElement, readonly formats: readonly PageFormat[], theme: string,
    private readonly now: () => PageFilesOptions, onStands: (own: boolean) => void) {
    const { port1, port2 } = new MessageChannel();
    this.port = port1;
    port1.onmessage = (e: MessageEvent) => {
      const told = (e.data ?? {}) as FromPage;
      if (told.own !== undefined) onStands(told.own);
      else if (told.done !== undefined) this.done(told.done, told);
      else if (told.ask !== undefined) this.serve(told.ask, told);
    };
    // The page has no origin to name; this tells it what the person's menu tells them.
    frame.contentWindow?.postMessage({ type: 'quring-page-files', formats, title: now().title, lang: currentLang(), theme, sight: sightOf(frame) }, '*', [port2]);
  }

  themeChanged(theme: string): void {
    this.port.postMessage({ theme });
  }

  sightChanged(): void {
    this.port.postMessage({ sight: sightOf(this.frame) });
  }

  close(): void {
    this.port.close();
    for (const { reject } of this.made.values()) reject(new Error('the page is gone'));
    this.made.clear();
  }

  /**
   * Resolves once the page began: with `now`, once it holds the screen, else once the person has it to pick from. The file comes after.
   *
   * @param how `now`: make it of what is shown, without the person picking. `add`: only hold this screen for a later one
   */
  async make(format: PageFormat, how: { now?: boolean; add?: boolean } = {}): Promise<{ slides?: number; pages?: number }> {
    const id = this.next++;
    this.sightChanged();
    const told = await new Promise<FromPage>((resolve, reject) => {
      const timer = window.setTimeout(() => reject(new Error(t('pageFile.noAnswer'))), MAKE_MS);
      const end = <T,>(then: (value: T) => void) => (value: T) => { window.clearTimeout(timer); this.made.delete(id); then(value); };
      this.made.set(id, { resolve: end(resolve), reject: end(reject) });
      this.port.postMessage({ id, make: format, ...how });
    });
    if (told.datasets) {
      void this.html(told.datasets).catch((e: unknown) => showAlert(t('pageFile.failed', { format: 'HTML', reason: e instanceof Error ? e.message : String(e) }), 'error'));
    }
    return { slides: told.slides, pages: told.pages };
  }

  private async html(datasets: Record<string, unknown>): Promise<void> {
    const { app, title, html, answers } = this.now();
    const result = await callPageFile(app, 'ExportReportHtml', {
      ...(html ? { html: html() } : {}), title, language: currentLang() === 'ko' ? 'ko' : 'en', datasets, answers: answers(),
    });
    const file = fileOf(result);
    if (result.isError || typeof file.text !== 'string') throw new Error(readOf(result).text);
    await this.save({ uri: file.name ?? `${title}.html`, mimeType: 'text/html', text: file.text });
  }

  private done(id: number, told: FromPage): void {
    const one = this.made.get(id);
    if (told.error === undefined) one?.resolve(told);
    else one?.reject(new Error(told.error));
  }

  private serve(ask: number, { call, read, save }: FromPage): void {
    const now = this.now();
    const work: Promise<unknown> = call ? callPageFile(now.app, call.name, call.arguments).then(readOf)
      : typeof read === 'string' ? now.read?.(read) ?? Promise.resolve(null) : this.save(save);
    work.then((result) => this.port.postMessage({ answer: ask, result }),
      (e: unknown) => this.port.postMessage({ answer: ask, error: e instanceof Error ? e.message : String(e) }));
  }

  private async save(resource: unknown): Promise<void> {
    const file = readAppFile({ contents: [{ type: 'resource', resource }] });
    if ('refused' in file) throw new Error(file.refused);
    // The page's script keeps what the person captured on these words and says nothing more.
    if (this.saving) throw new Error('Another file is waiting for the person');
    this.saving = true;
    try {
      if ((await this.now().save(file)) !== 'saved') throw new Error('Download denied by user');
    } finally {
      this.saving = false;
    }
  }
}

/** The console's question before it saves a file a page became. */
export function askToSavePage(title: string, file: AppFile): Promise<boolean> {
  return confirmDialog(t('app.file.confirmBody', { name: file.name, size: formatSize(file.bytes) }),
    { title, confirmLabel: t('app.file.save'), cancelLabel: t('part.cancel') });
}

function saveTool(files: PageFiles): { tool: AppTool; run: (args: Record<string, unknown>) => Promise<CallToolResult> } {
  return {
    tool: {
      name: 'save_as_file',
      description: 'Makes a file of what this page shows now, for the user to download: pptx (one slide for each screen held), '
        + 'pdf (the screens held just as they look, a long one over several pages), or html '
        + '(the whole page in one file, with the numbers it has now). It answers before the file is there. The user is then asked on their '
        + 'screen whether to save it, so tell them to answer there and never say it is saved. For several screens in one pptx or pdf, show '
        + 'each and call this with add true, and call it without add on the last one.',
      inputSchema: {
        type: 'object', required: ['format'], additionalProperties: false,
        properties: { format: { type: 'string', enum: [...files.formats] }, add: { type: 'boolean' } },
      },
    },
    run: async ({ format, add }) => {
      try {
        const { slides, pages } = await files.make(format as PageFormat, { now: true, add: add === true && format !== 'html' });
        const text = add === true && format !== 'html' ? `This screen is held as number ${slides}. No file is made yet.`
          : `The ${String(format)} file is being made${slides ? ` of ${slides} screen(s)` : ''}${pages ? `, ${pages} page(s)` : ''}. The user is asked on their screen whether to save it.`;
        return { content: [{ type: 'text', text }], isError: false };
      } catch (e) {
        return { content: [{ type: 'text', text: e instanceof Error ? e.message : String(e) }], isError: true };
      }
    },
  };
}

/**
 * The files of the page in this frame. `opened` is for the frame's `load`; `items` are the ones a menu of the console offers, none while the
 * page has a Share of its own.
 */
export function usePageFiles(frame: () => HTMLIFrameElement | null, options: PageFilesOptions, tools: () => AppTools | null): {
  opened: () => void; closed: () => void; items: MenuItem[];
} {
  const now = useRef({ options, frame, tools });
  now.current = { options, frame, tools };
  const files = useRef<PageFiles | null>(null);
  const [formats, setFormats] = useState<readonly PageFormat[]>([]);
  const theme = useTheme();
  const themeNow = useRef(theme);
  themeNow.current = theme;
  const opens = useRef(0);

  const closed = useCallback(() => {
    opens.current += 1;
    files.current?.close();
    files.current = null;
    setFormats([]);
  }, []);

  const opened = useCallback(() => {
    closed();
    const open = opens.current;
    void readFormats().then((can) => {
      const at = now.current.frame();
      if (opens.current !== open || !at || can.length === 0) return;
      const made: PageFiles = new PageFiles(at, can, themeNow.current, () => now.current.options, (own) => {
        if (files.current !== made) return;
        if (!own) setFormats(can);
        const { tool, run } = saveTool(made);
        now.current.tools()?.offer(tool, run);
      });
      files.current = made;
    });
  }, [closed]);

  useEffect(() => { files.current?.themeChanged(theme); }, [theme]);
  useEffect(() => {
    let asked = 0;
    const moved = () => { asked ||= requestAnimationFrame(() => { asked = 0; files.current?.sightChanged(); }); };
    window.addEventListener('scroll', moved, { capture: true, passive: true });
    window.addEventListener('resize', moved);
    return () => {
      cancelAnimationFrame(asked);
      window.removeEventListener('scroll', moved, { capture: true });
      window.removeEventListener('resize', moved);
    };
  }, []);
  useEffect(() => closed, [closed]);

  const start = (format: PageFormat) => {
    // What went wrong on the page it says there.
    files.current?.make(format).catch((e: unknown) => showAlert(e instanceof Error ? e.message : String(e), 'error'));
  };
  return {
    opened, closed,
    items: formats.map((format) => ({
      label: NAMES[format], desc: t(HINTS[format]), onSelect: () => start(format), testId: `page-file-${format}`,
    })),
  };
}

const NAMES = { pptx: 'PPT', pdf: 'PDF', html: 'HTML' } as const;
const HINTS = { pptx: 'pageFile.pptx.desc', pdf: 'pageFile.pdf.desc', html: 'pageFile.html.desc' } as const;
