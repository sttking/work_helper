import { useCallback, useEffect, useLayoutEffect, useRef, useState, type RefObject, type ReactNode } from 'react';
import { createPortal } from 'react-dom';
import { t } from '../../i18n';
import { Button } from '../../components/Button';
import { cx } from '../../components/cx';
import { Icon } from '../../components/Icon';
import { Loading } from '../../components/Loading';
import { Menu, type MenuItem } from '../../components/Menu';
import { confirmDialog } from '../../components/ConfirmDialog';
import { showAlert } from '../../components/Toast';
import { useDownload } from '../../screen/downloads';
import { CanvasError, downloadFile, listFiles, readCanvas } from '../api';
import { comparable, lastEarlier } from '../document/changes';
import { whyNot } from '../document/document';
import { holdsUnsent } from '../../desktop/unsent';
import { unsaved } from '../document/unsaved';
import { FileRefused, FileView } from '../document/FileView';
import { sessionFileReads } from '../document/reads';
import { useBoardEdit } from './useBoardEdit';
import { describeFailure } from '../failure';
import type { Row } from '../reducer';
import type { CanvasEntry } from '../types';
import { useTheme } from '../../theme';
import { drawn as drawnAnew } from '../../screen/hands';
import { useFindable } from '../../screen/find';
import { comes, useReloadable } from '../../screen/reload';
import { useWorkspaceVersion } from '../workspace/store';
import { ClosedTabs } from '../workspace/closedTabs';
import { SqlTabs } from '../workspace/db-sql-tabs';
import { NARROW } from '../workspace/narrow';
import { Workspace } from '../workspace/workspace';
import { canvasAnswers, canvasHost, clearCanvasIframe, renderCanvasIframe, themeChangedInCanvas } from './canvas-iframe';
import { saveBlob, type AppFile } from '../../host/download';
import { askToSavePage, usePageFiles } from '../../host/pageFiles';
import type { AttachmentLimits } from '../chat/attachments';
import { FRAME_FOCUSED, FRAME_PRESSED } from './frameTouched';
import { useCanvasFileSaves } from './CanvasFileDialog';
import { SaveAsAppDialog } from './SaveAsAppDialog';
import { anyKept, besides, isPageOf, keepTabs, keptTabs, keyOf, placedAt, tabKey, tabLabels, withTab, type CanvasTab, type NewTab } from './tabs';
import './workspace.css';

export interface CanvasState {
  sessionId: string;
  /** 선 차례대로. */
  tabs: CanvasTab[];
  /** 앞에 세운 탭 — 패널이 닫혀 있거나 SQL 탭이 서 있어도 남는다. */
  active: string | null;
  /** 화면에 지금 보이는 탭. */
  shown: CanvasTab | null;
  /** `loads` 를 세는 재료 — 답이 그 파일을 만들거나 고친 수. */
  madeTimes: (tab: CanvasTab) => number;
  /** 그려진 탭의 frame. 다 그린 문서만 있다. */
  frames: RefObject<Map<string, HTMLIFrameElement>>;
  /** 사람이 쓰거나 그렸고 저장하지 않은 페이지의 탭 — 닫으면 잃는다. */
  touched: RefObject<Set<string>>;
  /** 사람이 저장하기로 한 파일을 이 대화의 첨부로 둔다 — 놓인 이름을 돌려준다. */
  keepFile: (file: File, overwrite: boolean) => Promise<string>;
  /** 이 대화가 받는 첨부의 상한 — 서버가 말하기 전에는 없다. */
  attachmentLimits?: AttachmentLimits;
  /** 답이 낸 페이지를 앞에 세운다. */
  reveal: (name: string) => void;
  /** 사람이 누른 파일을 앞에 세운다 — 어떤 형식이든 열리고, 보일 수 없으면 까닭과 내려받기가 선다. */
  openFile: (name: string, size?: number, owner?: string) => void;
  /** 탭이 가리키던 파일이 다른 이름으로 저장됐다 — 그 자리에서 새 파일을 가리킨다. */
  moveTo: (key: string, name: string) => void;
  select: (key: string) => void;
  close: (key: string) => void;
  /** 탭의 자리를 옆으로 옮긴다. 끝에서는 그대로다. */
  move: (key: string, by: 1 | -1) => void;
  /** 닫은 탭을 있던 자리에 다시 앞에 세운다. 이미 서 있으면 false. */
  reopen: (tab: CanvasTab, at: number) => boolean;
}

interface Options {
  /** 지난 사건을 끝까지 받았다 — 그 뒤에 오는 `canvas` 항목만 방금 띄운 것이다. */
  caughtUp: boolean;
  /** 로그인한 사람 — 알기 전에는 undefined. 탭은 그 사람의 것으로 기억한다. */
  person: string | undefined;
  /** 이 대화의 작업 공간을 읽을 수 있는 사람인가(만든 사람뿐이다). 알기 전에는 null. */
  readable: boolean | null;
  /** 그 턴이 이 사람이 부탁한 것인가. */
  isMine: (workflowId: string) => boolean;
  /** 패널 자리에 사람이 연 다른 판이 서 있다. */
  covered: boolean;
  /** 탭 수의 상한. 0 이면 없다. */
  maxTabs: number;
  keepFile: CanvasState['keepFile'];
  attachmentLimits?: AttachmentLimits;
}

/**
 * 대화의 Canvas — 결과 패널의 Canvas 탭들. 답이 띄운 파일은 새 탭으로 서고, 사람이 보던 탭은 그대로 앞에 남는다. 패널이 닫혀 있으면
 * 그 탭으로 열되, 폰에서는 대화를 덮으므로 열지 않는다. 앞에 세우고 닫는 것은 사람이다.
 */
export function useCanvas(sessionId: string, entries: Row[], { caughtUp, person, readable, isMine, covered, maxTabs, keepFile, attachmentLimits }: Options): CanvasState {
  useWorkspaceVersion();
  const [{ tabs, active }, setOpen] = useState<{ tabs: CanvasTab[]; active: string | null }>({ tabs: [], active: null });
  const frames = useRef(new Map<string, HTMLIFrameElement>());
  // 여기까지 다룬 줄과 마지막 `canvas` 항목.
  const seen = useRef<{ rows: Set<string>; last: string | null } | null>(null);
  const touched = useRef(new Set<string>());
  useEffect(() => holdsUnsent(() => touched.current.size > 0, true), []);
  // 자리가 모자라도 걷지 않을 탭 — 보던 것과 저장하지 않은 것이 있는 것이다.
  const spared = useCallback((front: string | null) => (key: string) => key === front || touched.current.has(key) || unsaved.has(key), []);
  const visible = Workspace.isOpen() && Workspace.isCanvasActive();

  const bring = useCallback((key: string) => {
    const seenAt = Date.now();
    setOpen((was) => ({ tabs: was.tabs.map((tab) => (tab.key === key ? { ...tab, fresh: false, seenAt } : tab.key === was.active ? { ...tab, seenAt } : tab)),
      active: key }));
    Workspace.selectCanvas();
    Workspace.open();
  }, []);
  const put = useCallback((tab: NewTab) => {
    if (readable === false && tab.owner === sessionId) {
      showAlert(t('document.forbidden'), 'info');
      return;
    }
    setOpen((was) => ({ ...was, tabs: withTab(was.tabs, { ...tab, seenAt: Date.now() }, maxTabs, spared(was.active)) }));
    bring(keyOf(tab));
  }, [bring, maxTabs, spared, readable, sessionId]);

  useEffect(() => {
    // 남긴 탭이 누구의 것인지 알아야 세운다. 읽을 수 없는 사람에게는 파일 이름도 보이지 않는다.
    if (!caughtUp || readable !== true || person === undefined && anyKept()) return;
    const first = seen.current === null;
    const now = seen.current ??= { rows: new Set(), last: null };
    const came = takeNew(entries, now.rows);
    const last = came.at(-1)?.id;
    if (first) {
      const kept = person === undefined ? null : keptTabs(person, sessionId);
      now.last = last ?? kept?.last ?? null;
      // 처음 여는 대화에서는 마지막에 띄운 것만 — 지난 것 모두를 탭으로 세우지 않는다.
      const since = kept === null ? came.filter(stands).slice(-1) : arrivedSince(came, kept.last).filter(stands);
      const seenAt = Date.now();
      setOpen((was) => ({ active: was.active ?? kept?.active ?? null, tabs: [...since.map((e) => ({ name: e.name, answer: e.answer, owner: sessionId, fresh: kept !== null, seenAt })), ...was.tabs]
        .reduce((all, tab) => withTab(all, tab, maxTabs, spared(was.active)), kept?.tabs ?? []) }));
      return;
    }
    if (last === undefined) return;
    now.last = last;
    const mine = came.filter((e) => stands(e) && isMine(e.workflowId));
    if (mine.length === 0) return;
    const opened = Workspace.isOpen();
    const front = opened && Workspace.isCanvasActive();
    const seenAt = Date.now();
    setOpen((was) => ({ ...was, tabs: mine.reduce((all, e) => {
      const key = keyOf({ ...e, owner: sessionId });
      return withTab(all, { name: e.name, answer: e.answer, owner: sessionId, asFile: false, fresh: !(front && was.active === key), seenAt }, maxTabs, spared(was.active));
    }, was.tabs) }));
    if (opened || NARROW.matches) return;
    if (covered) showAlert(t('canvas.arrived.covered', { name: fileName(mine[0].name) }), 'info');
    else bring(keyOf({ ...mine[0], owner: sessionId }));
  }, [caughtUp, person, readable, entries, sessionId, maxTabs, isMine, covered, bring, spared]);

  useEffect(() => {
    if (seen.current !== null && person !== undefined) keepTabs(person, sessionId, { tabs, active, last: seen.current.last });
  }, [person, sessionId, tabs, active, entries]);

  const close = useCallback((key: string) => {
    if (active === key) {
      const next = besides(tabs, key);
      const left = SqlTabs.shownCells().at(-1);
      setOpen((was) => ({ ...was, active: next }));
      if (next === null && Workspace.isOpen() && Workspace.isCanvasActive()) {
        // 볼 탭이 없으면 옆의 SQL 탭으로 가고, 그것도 없으면 패널을 닫는다.
        if (left === undefined) Workspace.close();
        else SqlTabs.activate('mids' in left ? left.mids[left.mids.length - 1].id : left.tab.id);
      }
    }
    setOpen((was) => ({ ...was, tabs: was.tabs.filter((tab) => tab.key !== key) }));
  }, [active, tabs]);

  return {
    sessionId,
    tabs,
    active,
    shown: visible ? tabs.find((tab) => tab.key === active) ?? null : null,
    madeTimes: (tab) => (tab.owner === sessionId && tab.answer === undefined ? timesMade(entries, tab.name) : 0),
    frames,
    touched,
    keepFile,
    attachmentLimits,
    reveal: (name) => put({ name, owner: sessionId, asFile: false }),
    openFile: (name, size, owner = sessionId) => put({ name, owner, size, asFile: true }),
    moveTo: (key, name) => {
      const to = tabKey(sessionId, name);
      setOpen((was) => ({
        tabs: was.tabs.filter((tab) => tab.key !== to).map((tab) => (tab.key === key ? { key: to, name, owner: sessionId, asFile: true } : tab)),
        active: was.active === key ? to : was.active,
      }));
    },
    select: bring,
    close,
    move: (key, by) => setOpen((was) => ({ ...was, tabs: placedAt(was.tabs, key, was.tabs.findIndex((tab) => tab.key === key) + by) })),
    reopen: (tab, at) => {
      if (tabs.some((t) => t.key === tab.key)) return false;
      setOpen((was) => ({ ...was, tabs: placedAt(withTab(was.tabs, { ...tab, seenAt: Date.now() }, maxTabs, spared(was.active)), tab.key, at) }));
      bring(tab.key);
      return true;
    },
  };
}

interface Arrived { id: string; name: string; workflowId: string; answer?: string; gone?: boolean }

/** 탭으로 설 수 있는가 — 받은 줄에 없는 답이면 세울 것이 없다. 어디까지 보았는지에는 이것도 센다. */
const stands = (e: Arrived): boolean => e.gone !== true;

/** 아직 다루지 않은 `canvas` 항목, 온 차례대로. 본 줄은 `rows` 에 적는다 — 뒤늦게 앞에 이어 받은 옛 줄은 새로 띄운 것이 아니다. */
function takeNew(entries: Row[], rows: Set<string>): Arrived[] {
  const found: Arrived[] = [];
  for (let i = entries.length - 1; i >= 0 && !rows.has(entries[i].key); i--) {
    const { key, entry, workflowId } = entries[i];
    rows.add(key);
    if (entry.type !== 'canvas') continue;
    const { id, name, answer, of = workflowId } = entry as CanvasEntry;
    // 받은 줄에 없는 답이면 세울 탭이 없다 — 에이전트는 열리지 않았다고 듣는다.
    const gone = answer === true && of !== workflowId && !entries.some((row) => row.workflowId === of);
    found.unshift({ id, name, workflowId, answer: answer ? of : undefined, gone });
  }
  return found;
}

/** 떠나 있는 동안 띄운 것. 기억한 항목이 받은 줄에 없으면 그보다 앞선 것이라 모두 새것이다. */
function arrivedSince(entries: Arrived[], last: string | null): Arrived[] {
  return entries.slice(entries.findIndex((e) => e.id === last) + 1);
}

/** 답들이 그 파일을 만들거나 고친 수. */
function timesMade(entries: Row[], name: string): number {
  return entries.filter(({ entry }) => (entry.type === 'file' || entry.type === 'canvas') && !(entry as CanvasEntry).answer && (entry as CanvasEntry).name === name).length;
}

function useEarlier(owner: string, name: string | null, loads: string): string | null {
  const [found, setFound] = useState<{ of: string; earlier: string | null } | null>(null);
  const of = `${owner}/${name}#${loads}`;
  useEffect(() => {
    if (name === null || !comparable(name)) return;
    let live = true;
    listFiles(owner).then((files) => { if (live) setFound({ of, earlier: lastEarlier(name, files) }); },
      // 견줄 수 없을 뿐이다 — 파일은 그대로 보인다.
      () => undefined);
    return () => { live = false; };
  }, [owner, name, of]);
  return found?.of === of ? found.earlier : null;
}

function fileName(name: string): string {
  return name.split('/').pop() ?? name;
}

/** 사람이 닫는다. 저장하지 않은 화이트보드는 다시 열면 그대로 있다 — 페이지에 쓴 것은 탭과 함께 사라지므로 묻는다. */
export async function closeAsking(canvas: CanvasState, tab: CanvasTab): Promise<void> {
  const name = tabLabels(canvas.tabs)[canvas.tabs.indexOf(tab)];
  if (canvas.touched.current.has(tab.key) && !await confirmDialog(t('canvas.tab.unsaved', { name }),
    { danger: true, confirmLabel: t('canvas.close') })) return;
  const wasOpen = Workspace.isOpen();
  canvas.close(tab.key);
  ClosedTabs.put({ canvas: tab, at: canvas.tabs.indexOf(tab), withPanel: wasOpen && !Workspace.isOpen() });
}

/**
 * Canvas 의 탭 — 탭 줄에 SQL 탭들과 나란히 선다. 서 있는 탭이 보이는 것을 정한다: 이 탭이면 그 파일이, SQL 탭이면 그 탭의 편집기와
 * 결과 표가 보인다.
 */
export function CanvasTabCell({ canvas, tab }: { canvas: CanvasState; tab: CanvasTab }) {
  useWorkspaceVersion();
  const active = Workspace.isCanvasActive() && canvas.active === tab.key;
  const name = tabLabels(canvas.tabs)[canvas.tabs.indexOf(tab)];
  const close = () => closeAsking(canvas, tab);
  return (
    <div className={cx('db-sql-tab db-sql-tab--canvas', active && 'active', tab.fresh && 'is-fresh')} role="tab" tabIndex={0} aria-selected={active}
      data-looks="keeps" title={tab.name} data-testid="canvas-tab" data-canvas-tab={tab.key}
      onClick={() => canvas.select(tab.key)}
      onKeyDown={(e) => {
        if (e.key === 'Enter' || e.key === ' ') {
          e.preventDefault();
          canvas.select(tab.key);
        }
      }}
      onAuxClick={(e) => {
        if (e.button === 1) {
          e.preventDefault();
          void close();
        }
      }}>
      <span className="db-sql-tab-icon" aria-hidden><Icon name={tab.answer === undefined ? 'fileText' : 'chat'} /></span>
      <span className="db-sql-tab-label">{name}</span>
      {tab.fresh && <span className="visually-hidden">{t('canvas.tab.fresh')}</span>}
      <span className="db-sql-tab-close" role="button" aria-label={t('canvas.tab.close', { name })} data-testid="canvas-tab-close"
        onClick={(e) => {
          e.stopPropagation();
          void close();
        }}>✕</span>
    </div>
  );
}

/** 탭 하나가 보이는 파일 — 그 파일을 읽고 그리는 데 드는 것. */
export interface CanvasDoc {
  sessionId: string;
  tab: CanvasTab;
  isPage: boolean;
  /** 그린 페이지. 한 번도 드러난 적이 없거나 읽는 중이면 null. */
  html: string | null;
  /** 페이지를 읽지 못한 까닭. */
  refused: string | null;
  /** 읽을 때마다 바뀌는 값 — 다시 읽기를 눌렀거나 답이 그 파일을 고쳤다. */
  loads: string;
  /** 열린 파일의 마지막 앞 판 — 견줄 것이 없으면 null. */
  earlier: string | null;
  /** 앞 판과 다른 곳을 표시하고 있다. */
  comparing: boolean;
  toggleCompare: () => void;
  reload: () => void;
}

function useCanvasDoc(canvas: CanvasState, tab: CanvasTab): CanvasDoc {
  const { sessionId } = canvas;
  const { key, name, owner } = tab;
  const isPage = isPageOf(sessionId, tab);
  const shown = canvas.shown?.key === key;
  const [refused, setRefused] = useState<string | null>(null);
  const [html, setHtml] = useState<string | null>(null);
  const [reloads, setReloads] = useState(0);
  const [comparing, setComparing] = useState(false);
  const loaded = useRef<string | null>(null);
  const loads = `${reloads}.${canvas.madeTimes(tab)}`;
  const now = useRef({ canvas, tab });
  now.current = { canvas, tab };

  // 드러난 동안에만 읽는다 — 뒤에 선 탭은 앞에 설 때 읽고, 한 번 그린 것은 바뀌지 않았으면 다시 읽지 않는다.
  useEffect(() => {
    if (!isPage || !shown || loaded.current === loads) return;
    loaded.current = loads;
    let live = true;
    setHtml(null);
    setRefused(null);
    readCanvas(sessionId, name).then(
      (page) => {
        if (!live) return;
        live = false;
        setHtml(page);
      },
      (e: unknown) => {
        if (!live) return;
        loaded.current = null;
        // 이 대화의 작업 공간을 볼 수 없는 사람에게는 답이 띄운 탭이 서지 않는다.
        if (!now.current.tab.asFile && e instanceof CanvasError && e.status === 403) now.current.canvas.close(key);
        else setRefused(whyNot(e));
      },
    );
    return () => {
      if (live && loaded.current === loads) loaded.current = null;
      live = false;
    };
  }, [sessionId, key, name, isPage, shown, loads]);

  const earlier = useEarlier(owner, shown && !isPage ? name : null, loads);
  return {
    sessionId, tab, isPage, html, refused, loads, earlier,
    comparing: comparing && earlier !== null,
    toggleCompare: () => setComparing((on) => !on),
    reload: () => setReloads((n) => n + 1),
  };
}

function downloadShown({ tab }: CanvasDoc): void {
  downloadFile(tab.owner, tab.name).catch((e: unknown) => showAlert(describeFailure(e), 'error'));
}

/**
 * 패널 머리의 Canvas 손잡이 — 앞에 선 페이지를 앱으로 저장하고, 내려받고, 다시 읽는다. 내려받기는 어떤 파일이든 같은 자리에 선다.
 *
 * @param formats 페이지를 바꿔 받을 수 있는 형식. 있으면 내려받기가 원본과 이것들의 목록이 된다
 */
function CanvasActions({ doc, formats }: { doc: CanvasDoc; formats: MenuItem[] }) {
  const [saving, setSaving] = useState(false);
  const { owner, name } = doc.tab;
  const at = useDownload({ what: 'file', name, open: true, save: () => downloadFile(owner, name) });
  return (
    <>
      {doc.isPage && (
        <Button variant="secondary" size="sm" onClick={() => setSaving(true)} disabled={doc.html === null} data-testid="canvas-save">
          {t('canvas.save')}
        </Button>
      )}
      {doc.earlier !== null && (
        <Button variant="secondary" size="sm" data-looks="keeps" onClick={doc.toggleCompare} data-testid="canvas-changes">
          {t(doc.comparing ? 'canvas.changes.hide' : 'canvas.changes.show')}
        </Button>
      )}
      {formats.length > 0 ? (
        <span ref={at} data-testid="canvas-download">
          <Menu icon="download" label={t('session.file.download', { name: fileName(name) })} items={[
            { label: t('canvas.download.original'), desc: t('canvas.download.original.desc'), onSelect: () => downloadShown(doc), testId: 'canvas-download-original' },
            ...formats,
          ]} />
        </span>
      ) : (
        <button ref={at} type="button" className="workspace-panel-btn" data-tooltip={t('session.file.download', { name: fileName(name) })}
          data-tooltip-pos="bottom" aria-label={t('session.file.download', { name: fileName(name) })} data-testid="canvas-download" onClick={() => downloadShown(doc)}>
          <Icon name="download" />
        </button>
      )}
      <button type="button" className="workspace-panel-btn" onClick={doc.reload}
        data-tooltip={t('canvas.reload')} data-tooltip-pos="bottom" aria-label={t('canvas.reload')}>
        <Icon name="refresh" />
      </button>
      <span className="workspace-bar-sep" aria-hidden />
      {saving && <SaveAsAppDialog sessionId={doc.sessionId} page={name} onClose={() => setSaving(false)} />}
    </>
  );
}

/**
 * Canvas 의 칸 — 탭마다 하나씩 서고 앞의 것만 보인다. 한 번 드러난 탭은 뒤로 가도 그대로 남아, 되찾으면 사람이 보던 상태다. 아직 드러난
 * 적이 없는 탭은 그리지 않는다.
 *
 * @param head 패널 머리에서 앞에 선 탭의 손잡이가 설 자리
 * @param answerOf 그 턴의 답을 대화에 선 그대로 그린다
 */
export function CanvasViews({ canvas, head, answerOf }: { canvas: CanvasState; head: HTMLElement | null; answerOf?: (workflowId: string) => ReactNode }) {
  const [met, setMet] = useState<ReadonlySet<string>>(new Set());
  const front = canvas.shown?.key;
  useLayoutEffect(() => {
    if (front !== undefined) setMet((was) => (was.has(front) ? was : new Set(was).add(front)));
  }, [front]);
  return canvas.tabs.filter((tab) => tab.key === front || met.has(tab.key))
    .map((tab) => (tab.answer === undefined ? <CanvasView key={tab.key} canvas={canvas} tab={tab} head={head} /> : (
      <section key={tab.key} className={cx('workspace-view dashboard-overlay', canvas.active === tab.key && 'active')} aria-label={tab.name} data-canvas={tab.name} data-testid="canvas-answer">
        <div className="canvas-answer">{answerOf?.(tab.answer)}</div>
      </section>
    )));
}

function CanvasView({ canvas, tab, head }: { canvas: CanvasState; tab: CanvasTab; head: HTMLElement | null }) {
  const doc = useCanvasDoc(canvas, tab);
  const { html } = doc;
  const { frames, touched, sessionId } = canvas;
  const frame = useRef<HTMLIFrameElement | null>(null);
  const drawn = useRef<string | null>(null);
  const theme = useTheme();
  const saves = useCanvasFileSaves(canvas, tab.name);
  const files = usePageFiles(() => frame.current, {
    title: fileName(tab.name).replace(/\.html?$/i, ''),
    html: () => html,
    answers: () => (frame.current ? canvasAnswers(frame.current) : []),
    save: async (file) => {
      if (!(await askToSavePage(t('canvas.download.confirm', { page: fileName(tab.name) }), file))) return 'declined';
      saveBlob(file);
      return 'saved';
    },
  }, () => (frame.current ? canvasHost(frame.current)?.tools ?? null : null));
  const edit = useBoardEdit(canvas, tab);
  const active = canvas.active === tab.key;
  useKeepFocus(frame, html);
  const pages = useRef(0);
  useEffect(() => { if (html !== null) pages.current += 1; }, [html]);
  const stands = active && Workspace.isOpen() && Workspace.isCanvasActive();
  useFindable('canvas', frame, stands && doc.isPage && html !== null);
  useReloadable('canvas', !stands ? null : {
    lost: () => touched.current.has(tab.key) || unsaved.has(tab.key),
    load: async () => {
      const before = pages.current;
      doc.reload();
      // A file says nothing of when it was read.
      if (doc.isPage) return comes(() => pages.current > before);
      await drawnAnew();
      return true;
    },
  });

  useLayoutEffect(() => {
    const iframe = frame.current;
    if (html === null) {
      drawn.current = null;
      frames.current.delete(tab.key);
    }
    if (!iframe || html === null || drawn.current === html) return;
    drawn.current = html;
    frames.current.set(tab.key, iframe);
    saves.dismiss();
    touched.current.delete(tab.key);
    const saveFile = async (file: AppFile) => {
      touched.current.add(tab.key);
      const outcome = await saves.save(file);
      if (outcome === 'saved') touched.current.delete(tab.key);
      return outcome;
    };
    renderCanvasIframe(iframe, sessionId, html, { saveFile, onTouched: () => touched.current.add(tab.key) }).catch((e: unknown) => {
      showAlert(t('canvas.loadFailed', { message: e instanceof CanvasError ? `HTTP ${e.status}` : String(e) }), 'error');
    });
  }, [frames, touched, tab.key, html, sessionId, saves.save, saves.dismiss]);

  useEffect(() => {
    if (frame.current) themeChangedInCanvas(frame.current, theme);
  }, [theme]);

  useEffect(() => {
    const iframe = frame.current;
    const held = frames.current;
    const written = touched.current;
    return () => {
      drawn.current = null;
      held.delete(tab.key);
      written.delete(tab.key);
      clearCanvasIframe(iframe);
    };
  }, [frames, touched, tab.key]);

  const { name, owner, size } = tab;
  const actions = active && head !== null && Workspace.isCanvasActive() && createPortal(<CanvasActions doc={doc} formats={files.items} />, head);
  if (!doc.isPage) {
    return (
      <section className={cx('workspace-view dashboard-overlay', active && 'active')} aria-label={t('canvas.label')} data-canvas={fileName(name)} data-testid="canvas-view">
        {actions}
        <FileView name={name} size={size} source={`${owner}/${name}`} loads={doc.loads} edit={edit} reads={sessionFileReads(owner, name)}
          before={doc.comparing && doc.earlier !== null ? { name: doc.earlier, reads: sessionFileReads(owner, doc.earlier) } : undefined}
          onDownload={() => downloadShown(doc)} />
      </section>
    );
  }
  return (
    <section className={cx('workspace-view dashboard-overlay', active && 'active')} aria-label={t('canvas.label')} data-canvas={fileName(name)} data-testid="canvas-view">
      {actions}
      <div className="dashboard-body">
        {html === null && (
          <div className="dashboard-placeholder">
            {doc.refused === null ? <Loading />
              : <FileRefused name={name} size={size} reason={doc.refused} onDownload={() => downloadShown(doc)} />}
          </div>
        )}
        {/* 문서는 renderCanvasIframe 이 건다 — src 를 React 가 쥐면 다시 그릴 때마다 문서가 새로 뜬다. */}
        <iframe ref={frame} className="dashboard-iframe" title={fileName(name)} sandbox="allow-scripts" data-testid="canvas-frame"
          onLoad={(e) => (canvasHost(e.currentTarget) ? files.opened() : files.closed())}
          style={html === null ? { display: 'none' } : undefined} />
      </div>
      {saves.dialog}
    </section>
  );
}

// 사람이 페이지를 누른 것과 그 페이지가 포커스를 얻는 것을 한 동작으로 보는 틈. 누름은 다른 창의 말이라 늦게 닿는다.
const PRESS_HEARD_MS = 200;

/**
 * 페이지의 script 가 스스로 포커스를 가져가지 못하게 한다 — 사람이 말을 쓰는 동안 에이전트가 띄운 페이지가 서면 치던 글자가 페이지로
 * 간다. 사람이 그 페이지를 누르거나 Tab 으로 들어간 것은 그대로 둔다. 데스크톱 앱이 찾은 말이 그 페이지에 있을 때도 그렇다.
 */
function useKeepFocus(frame: RefObject<HTMLIFrameElement | null>, html: string | null) {
  useEffect(() => {
    if (html === null) return;
    let last = document.activeElement;
    let tabbing = false;
    let finding = false;
    let pressedAt = -Infinity;
    let waiting: number | undefined;
    const onFocus = (e: FocusEvent) => { last = e.target as Element; };
    const onKey = (e: globalThis.KeyboardEvent) => { tabbing = e.key === 'Tab' && !e.ctrlKey; };
    const onMessage = (e: MessageEvent) => {
      const said = (e.data as { type?: unknown } | null)?.type;
      if (said === FRAME_PRESSED) pressedAt = Date.now();
      else if (said === FRAME_FOCUSED && e.source === frame.current?.contentWindow && !tabbing) takeBack();
    };
    const standing = () => (last instanceof HTMLElement && last.isConnected && last !== document.body && last !== frame.current ? last : null);
    // 화면은 입력칸에 있다고 아는데 글자는 페이지로 간다 — 떠났다가 다시 들어가야 돌아온다.
    const takeBack = () => {
      const back = standing();
      if (finding || back === null || document.activeElement !== back || Date.now() - pressedAt < PRESS_HEARD_MS) return;
      back.blur();
      window.focus();
      back.focus({ preventScroll: true });
    };
    const giveBack = () => {
      const iframe = frame.current;
      if (finding || iframe === null || document.activeElement !== iframe || Date.now() - pressedAt < PRESS_HEARD_MS) return;
      const back = standing();
      if (back === null) iframe.blur();
      else back.focus({ preventScroll: true });
    };
    // 찾기는 찾은 말이 있는 페이지에 포커스를 두고 거기서 다음으로 간다 — 되가져오면 그 페이지의 나머지 말을 건너뛴다.
    const onFind = () => { finding = true; };
    const onFindEnd = () => { finding = false; };
    const onBlur = () => {
      if (tabbing) return;
      window.clearTimeout(waiting);
      // 마우스가 페이지 위에 있으면 누른 것일 수 있다 — 페이지가 누름을 알릴 틈을 둔다.
      if (frame.current?.matches(':hover')) waiting = window.setTimeout(giveBack, PRESS_HEARD_MS / 2);
      else giveBack();
    };
    document.addEventListener('focusin', onFocus);
    document.addEventListener('keydown', onKey, true);
    window.addEventListener('blur', onBlur);
    window.addEventListener('message', onMessage);
    window.addEventListener('quring:find', onFind);
    window.addEventListener('quring:find-end', onFindEnd);
    return () => {
      window.clearTimeout(waiting);
      document.removeEventListener('focusin', onFocus);
      document.removeEventListener('keydown', onKey, true);
      window.removeEventListener('blur', onBlur);
      window.removeEventListener('message', onMessage);
      window.removeEventListener('quring:find', onFind);
      window.removeEventListener('quring:find-end', onFindEnd);
    };
  }, [frame, html]);
}
