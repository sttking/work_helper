// web_quvi templates/chat/fragments/workspace.html 의 데이터 패널(「SQL & 데이터」 탭)과 db-sql-tabs.js·db-sql-pane.js·
// db-table-view.js 가 그리던 DOM 을 React 로 옮긴 것. 판단은 모두 같은 디렉토리의 모듈(SqlTabs·DbSqlPane·DbTableView·Workspace)이
// 하고, 여기는 그 상태를 web_quvi 와 같은 class 로 그린다.
//
// 머리 줄은 하나다 — 탭 줄(Canvas 탭과 SQL 탭들)과, 끝의 [전체 화면]·[닫기]. SQL 탭은 위에서부터 액션 바 · SQL 편집기 · 결과 표. 두 칸이 보는 대상이 같은 하나의 질의라 읽는 순서가 있다(무엇을 물었나 → 무엇이 나왔나).
import './workspace.css';
import { Fragment, useEffect, useLayoutEffect, useRef, useState, type ClipboardEvent, type KeyboardEvent, type PointerEvent, type ReactNode, type Ref } from 'react';
import { ICONS } from '@vendor/chat-js/chat/icons.js';
import { t } from '../../i18n';
import { Button } from '../../components/Button';
import { EmptyState } from '../../components/EmptyState';
import { Loading } from '../../components/Loading';
import { FormGroup } from '../../components/FormGroup';
import { Modal } from '../../components/Modal';
import { NO_FOLDER, type Folder } from '../../components/listFolderCore';
import { showAlert } from '../../components/Toast';
import { cx } from '../../components/cx';
import { useDownload } from '../../screen/downloads';
import { useFramePart } from '../../screen/frame';
import { CanvasTabCell, CanvasViews, type CanvasState } from '../canvas/CanvasPane';
import { tn } from '../data/breakdown';
import { CtxMenu } from '../data/CtxMenu';
import { DbGrid } from '../data/DbGrid';
import { DbInfoFold } from '../data/DbInfoFold';
import { DbExport } from './db-export';
import { DbSqlPane } from './db-sql-pane';
import { ShapedSql } from './db-shaped-sql';
import { ShapedSqlView } from './ShapedSqlView';
import { useCloseTabKey } from './closeTabKey';
import { MANUAL_SET, SqlTabs, type Tab } from './db-sql-tabs';
import { DbTableView, LOAD_MORE_THRESHOLD_PX } from './db-table-view';
import { AppliedAccess, QueryBreakdown } from './info';
import { SidebarSavedSql, type SavedSqlItem } from './sidebar-saved-sql';
import { SavedSqlFolders } from './saved-sql-folders';
import { NamePrompt } from './name-prompt';
import { APPROVE, DECLINE, ScreenAsk } from './screen-ask';
import { ReleaseRequestDialogs, ResultReleaseLine } from './ReleaseRequests';
import { UndeclaredInquiriesDialog } from './UndeclaredInquiries';
import { InquiryPurposeDialog } from './InquiryPurpose';
import { ChatState } from './state';
import { useWorkspaceVersion } from './store';
import { useTabKeys } from './tabKeys';
import { WorkspaceList } from './workspace-list';
import { NARROW } from './narrow';
import { Workspace } from './workspace';

const icon = (name: string) => ({ __html: ICONS[name] ?? '' });

/**
 * 대화 옆의 Canvas 패널 — 탭 줄에 Canvas 페이지와 SQL 편집기 탭이 나란히 선다. 닫혀 있어도 그대로 서 있다(폭
 * 0) — 열린 탭·편집기·그린 Canvas 가 남아 다시 열면 하던 자리가 이어진다.
 *
 * @param shown 닫혔어도 아직 밀려 나가는 중이면 참이다
 */
export function WorkspacePanel({ canvas: current, panelRef, shown = false, answerOf }: {
  canvas?: CanvasState; panelRef?: Ref<HTMLDivElement>; shown?: boolean; answerOf?: (workflowId: string) => ReactNode;
}) {
  useWorkspaceVersion();
  useCloseTabKey(current);
  useTabKeys(current);
  const open = Workspace.isOpen();
  // 밀려 나가는 동안은 닫을 때 보이던 것을 그대로 그린다 — 닫힌 Canvas 는 견주던 앞 판을 놓고, 마지막 탭을 닫았으면 탭까지 걷힌다.
  const held = useRef(current);
  if (open || !shown) held.current = current;
  const canvas = held.current;
  const fullLabel = t(Workspace.full ? 'chat_page.workspace.exitFullscreen' : 'chat_page.workspace.fullscreen');
  // A phone has one column: there the Canvas is as wide as it gets, and has no button for it.
  useFramePart('canvas_size', open && !NARROW.matches ? (Workspace.full ? 'wide' : 'normal') : null, (way) => Workspace.applyFull(way === 'wide'));
  const [canvasHead, setCanvasHead] = useState<HTMLElement | null>(null);
  return (
    <div ref={panelRef} id="workspace" className="workspace" data-workspace-surface={Workspace.activeSurface}
      inert={!open} data-testid="workspace">
      <div className="workspace-topbar">
        <TabStrip canvas={canvas} />
        <div className="workspace-panel-controls">
          <span className="workspace-canvas-head" ref={setCanvasHead} />
          <button type="button" className="workspace-panel-btn" id="workspaceFullBtn" aria-pressed={Workspace.full}
            aria-label={fullLabel} data-tooltip={fullLabel} data-tooltip-pos="bottom"
            onClick={() => Workspace.applyFull(!Workspace.full)}>
            <span dangerouslySetInnerHTML={icon(Workspace.full ? 'minimize' : 'maximize')} />
          </button>
          <button type="button" className="workspace-panel-btn" id="workspaceCloseBtn"
            aria-label={t('chat_page.workspace.close')} data-tooltip={t('chat_page.workspace.close')} data-tooltip-pos="bottom"
            onClick={() => Workspace.close()}>
            <span dangerouslySetInnerHTML={icon('close')} />
          </button>
        </div>
      </div>
      <div className="workspace-body">
        {!canvas?.tabs.some((tab) => tab.key === canvas.active) && (
          <div className="workspace-empty" id="reportEmpty">
            <p className="workspace-empty-hint">{t('chat_page.data.empty')}</p>
          </div>
        )}
        {canvas && <CanvasViews canvas={canvas} head={canvasHead} answerOf={answerOf} />}
        <DataView />
      </div>
      <WorkspaceListModal />
      <NamePromptDialog />
      <InquiryPurposeDialog />
      <UndeclaredInquiriesDialog />
      <ReleaseRequestDialogs />
      <ScreenAskDialog />
      {SavedSqlFolders.menu && (
        <CtxMenu x={SavedSqlFolders.menu.x} y={SavedSqlFolders.menu.y} items={SavedSqlFolders.menu.items}
          onClose={() => SavedSqlFolders.closeMenu()} />
      )}
      {SqlTabs.midsMenu && (
        <CtxMenu x={SqlTabs.midsMenu.x} y={SqlTabs.midsMenu.y} items={SqlTabs.midsMenu.items} onClose={() => SqlTabs.closeMidsMenu()} />
      )}
    </div>
  );
}

/** 탭 줄 — 지금 묶음의 칸들과 [+](직접 연 데이터에만). 칸을 그리는 것은 db-sql-tabs.js renderTab·renderMids 그대로다. */
function TabStrip({ canvas }: { canvas?: CanvasState }) {
  const list = useRef<HTMLDivElement>(null);
  const add = useRef<HTMLButtonElement>(null);
  const cells = SqlTabs.shownCells();

  const seen = useRef('');

  // 새로 붙은 탭이 줄 밖에 있으면 붙은 줄 모른다 — 둘 다 들지 않으면 앞에 선 것이 먼저다. 화살표로 옮겨 갔으면 캐럿도 따라간다.
  useLayoutEffect(() => {
    const activeEl = list.current?.querySelector<HTMLElement>('.db-sql-tab.active');
    const fresh = [...(list.current?.querySelectorAll<HTMLElement>('.db-sql-tab.is-fresh') ?? [])].at(-1);
    const now = [activeEl, fresh].map((el) => el && [...list.current!.children].indexOf(el)).concat(list.current?.children.length).join();
    if (now !== seen.current) {
      seen.current = now;
      for (const el of [fresh, activeEl]) el?.scrollIntoView?.({ block: 'nearest', inline: 'nearest' });
    }
    if (SqlTabs.focusActive) {
      SqlTabs.focusActive = false;
      activeEl?.focus({ preventScroll: true });
    }
  });

  const onKeyDown = (e: KeyboardEvent<HTMLDivElement>) => {
    const tabEls = [...(list.current?.children ?? [])] as HTMLElement[];
    SqlTabs.onArrowKey(e, tabEls, add.current && !add.current.hidden ? add.current : null);
  };

  return (
    <div className="db-sql-tabs" id="dbSqlTabs" role="tablist" aria-label={t('chat_page.workspace.openTabs')}
      onKeyDown={onKeyDown}>
      <div className="db-sql-tabs-list" id="dbSqlTabsList" ref={list}>
        {canvas?.tabs.map((tab) => <CanvasTabCell key={tab.key} canvas={canvas} tab={tab} />)}
        {cells.map((cell) => ('mids' in cell
          ? <MidsCell key={`mids-${cell.mids[0].id}`} mids={cell.mids} />
          : <TabCell key={cell.tab.id} tab={cell.tab} />))}
      </div>
      <button type="button" className="db-sql-tab-add" id="dbSqlTabAdd" ref={add} hidden={SqlTabs.currentSet !== MANUAL_SET}
        title={t('chat_page.workspace.newTab')} aria-label={t('chat_page.workspace.newTab')}
        onClick={() => (WorkspaceList.isOpen() ? WorkspaceList.close() : WorkspaceList.openData())}>+</button>
    </div>
  );
}

function TabCell({ tab }: { tab: Tab }) {
  const active = Workspace.isSqlActive() && tab.id === SqlTabs.activeId;
  const title = SqlTabs.labelOf(tab, { row: true });
  return (
    <div
      className={cx('db-sql-tab', active && 'active',
        // 아직 안 돌린 문장 표시 — 결과를 받을 항목 탭은 빈 것이 아니다.
        !tab.result && !tab.error && !tab.fetchPage && 'is-empty',
        !!tab.error && 'is-error', SqlTabs.touched(tab) && 'is-dirty')}
      role="tab" data-looks="keeps" tabIndex={0} aria-selected={active} data-tab-id={String(tab.id)} data-testid={`sql-tab-${tab.id}`}
      // SQL 을 감춘 화면에서는 툴팁에도 문장이 실리지 않는다 — 감춘 것이 편집기가 아니라 SQL 이다.
      title={DbSqlPane.hidden ? tab.tooltip : (tab.tooltip ? `${tab.tooltip}\n\n${tab.sql}` : tab.sql)}
      onClick={() => SqlTabs.activate(tab.id)}
      onKeyDown={(e) => {
        if (e.key === 'Enter' || e.key === ' ') {
          e.preventDefault();
          SqlTabs.activate(tab.id);
        }
      }}
      // 가운데 클릭으로 닫기 — 탭 줄의 관례다.
      onAuxClick={(e) => {
        if (e.button === 1) {
          e.preventDefault();
          void SqlTabs.close(tab.id);
        }
      }}
    >
      <span className="db-sql-tab-label">{title}</span>
      <span className="db-sql-tab-close" role="button" aria-label={tn('chat_db.dbSqlTabs.closeTab', title)}
        onClick={(e) => {
          e.stopPropagation();
          void SqlTabs.close(tab.id);
        }}>✕</span>
    </div>
  );
}

/** 중간 조회를 접은 칸. 칸에는 ✕ 가 없다 — 닫기는 메뉴 끝에 둔다. */
function MidsCell({ mids }: { mids: Tab[] }) {
  const active = (Workspace.isSqlActive() && mids.find((m) => m.id === SqlTabs.activeId)) || null;
  const open = (el: HTMLElement) => {
    const rect = el.getBoundingClientRect();
    SqlTabs.openMidsMenu({ left: rect.left, bottom: rect.bottom }, mids);
  };
  return (
    <div className={cx('db-sql-tab db-sql-tab--group', !!active && 'active', mids.some((m) => SqlTabs.touched(m)) && 'is-dirty')}
      role="tab" data-looks="keeps" aria-haspopup="menu" tabIndex={0} aria-selected={!!active} data-tab-id={String((active || mids[0]).id)}
      title={t(mids[0].stopped ? 'chat_db.dbSqlTabs.stoppedMidQueriesHint' : 'chat_db.dbSqlTabs.midQueriesHint')}
      onClick={(e) => open(e.currentTarget)}
      onKeyDown={(e) => {
        if (e.key === 'Enter' || e.key === ' ' || e.key === 'ArrowDown') {
          e.preventDefault();
          open(e.currentTarget);
        }
      }}>
      <span className="db-sql-tab-label">{tn('chat_db.dbSqlTabs.midQueries', mids.length)}</span>
      <span className="db-sql-tab-caret" dangerouslySetInnerHTML={icon('chevronDown')} />
    </div>
  );
}

/** SQL 탭의 몸 — 이 탭의 액션 바, 권한 고지, 「조회 정보」, 편집기와 결과 표. */
function DataView() {
  const breakdown = QueryBreakdown.current;
  const rules = AppliedAccess.current;
  const showSql = !DbSqlPane.hidden;
  return (
    <section id="dataView" className={cx('workspace-view db-view', SqlTabs.folded && 'is-sql-folded')}>
      <div className="workspace-bar">
        <span className="db-view-title" id="dbViewTitle" title={DbTableView.titleTooltip}>{DbTableView.title}</span>
        <span className="db-view-access" id="dbViewAccessBadge" hidden={!DbTableView.accessBadge}
          title={t('chat_page.data.access.title')}>{t('chat_page.data.access')}</span>
        <span className={cx('db-view-stat db-view-stat--rows', DbTableView.rowInfoPending && 'db-view-stat--pending')}
          id="dbViewRowInfo" title={DbTableView.rowInfo} data-testid="db-view-row-info">
          {DbTableView.rowInfoPending ? <Loading inline /> : DbTableView.rowInfo}
        </span>
        <span className="db-view-stat db-view-readonly" id="dbViewSharedChip" hidden={!DbSqlPane.readOnly || !DbSqlPane.readOnlyBadge}
          title={DbSqlPane.readOnlyDetail}>{DbSqlPane.readOnlyBadge}</span>
        <div className="workspace-bar-actions">
          {/* SQL 접기 — 대화의 답에서 온 탭은 사람의 설정대로 접힌 채 열린다. 돌릴 수 없는 탭에서도 선다(펼 길은 남아야 한다). */}
          <button type="button" data-looks="keeps" className="db-view-text-btn db-sql-fold" id="dbSqlFoldBtn" hidden={!showSql}
            aria-controls="dbSqlPane" aria-expanded={!SqlTabs.folded} title={t('chat_page.data.sqlFold.title')}
            onClick={() => SqlTabs.toggleFold()}>
            <span dangerouslySetInnerHTML={icon('chevronRight')} />
            {t(DbTableView.body.kind === 'unread' && SqlTabs.folded ? 'chat_page.data.sqlFold.show' : 'chat_page.data.sqlFold')}
          </button>
          <div className="db-view-bar-sql" id="dbSqlActions" hidden={!showSql || !DbSqlPane.runnable}>
            {/* 결과를 다시 받지 못한 자리에는 본문에 [다시 실행] 이 선다 — 같은 일을 하는 주 단추를 둘 세우지 않는다. */}
            {DbTableView.body.kind !== 'unread' && (
              <Button variant="primary" size="sm" className="db-sql-run" id="dbSqlRunBtn" title={t('chat_page.data.run.title')}
                busy={DbSqlPane.running} onClick={() => void DbSqlPane.run()}>
                {t('chat_page.data.run')}
              </Button>
            )}
            <button type="button" className="db-view-text-btn" id="dbSqlShapedBtn" hidden={!ShapedSql.offered()}
              title={t('chat_page.data.shapedSql.title')} onClick={() => void ShapedSql.open()}>
              {t('chat_page.data.shapedSql')}
            </button>
          </div>
          {/* 저장은 SQL 묶음 밖이다 — 감춘 사람에게도 지금 보고 있는 결과를 이름 붙여 두는 일은 그대로 있다(그 사람 목록에서는 「저장된
              데이터」). 돌릴 곳이 없는 문장은 저장해도 돌 곳이 없어 함께 숨는다. 이 배포의 quvi 에 그 도구가 없으면 서지 않는다. */}
          {SidebarSavedSql.available && (
            <button type="button" className="db-view-icon-btn db-sql-save" id="dbSqlSaveBtn" hidden={!DbSqlPane.runnable}
              data-tooltip={t(DbSqlPane.hidden ? 'chat_db.dbSqlPane.saveData' : 'chat_db.dbSqlPane.saveSql')} data-tooltip-pos="bottom"
              aria-label={t(DbSqlPane.hidden ? 'chat_db.dbSqlPane.saveData' : 'chat_db.dbSqlPane.saveSql')}
              onClick={() => void SidebarSavedSql.saveCurrent()}>
              <span dangerouslySetInnerHTML={icon('save')} />
            </button>
          )}
          <span className="workspace-bar-sep" aria-hidden="true" />
          {ChatState.policy.resultExport && <ExportMenu />}
        </div>
      </div>
      <div className="db-view-note" id="dbViewNote" hidden={!DbTableView.notices}>{DbTableView.notices}</div>
      <ResultReleaseLine />
      {(breakdown || rules) && (
        <DbInfoFold foldId="workspace" head={{ columns: [], queryBreakdown: breakdown ?? undefined, accessRules: rules ?? undefined }} />
      )}
      {showSql && <ShapedSqlView />}
      <div className="db-view-main">
        <SqlPane />
        <TableBody />
      </div>
    </section>
  );
}

/**
 * 지금 본문에 뜬 것을 파일로 — 테이블 미리보기·편집기 결과·답의 항목. 본문에 표가 없으면(첫 화면) 받을 것이 없다고 알린다(web_quvi 와
 * 같다).
 */
function ExportMenu() {
  const [open, setOpen] = useState(false);
  const ref = useRef<HTMLDivElement>(null);
  const at = useDownload(...(DbExport.target() ? DbExport.formats() : []).map(({ format }) => ({ what: 'data' as const, name: format, save: () => DbExport.download(format) })));
  useEffect(() => {
    if (!open) return;
    const close = (e: Event) => {
      if (e instanceof KeyboardEvent ? e.key === 'Escape' : !ref.current?.contains(e.target as Node)) setOpen(false);
    };
    document.addEventListener('click', close);
    document.addEventListener('keydown', close);
    return () => {
      document.removeEventListener('click', close);
      document.removeEventListener('keydown', close);
    };
  }, [open]);
  const toggle = () => {
    if (!open && (!DbExport.target() || DbExport.formats().length === 0)) {
      showAlert(t('chat_db.export.nothing'), 'info');
      return;
    }
    setOpen((o) => !o);
  };
  return (
    <div className="db-view-export" ref={ref}>
      <button ref={at} type="button" className={cx('db-view-icon-btn', DbExport.running && 'is-busy')} id="dbExportBtn"
        data-tooltip={t('chat_page.data.export')} data-tooltip-pos="bottom" aria-label={t('chat_page.data.export')}
        disabled={DbExport.running} onClick={toggle}>
        <span dangerouslySetInnerHTML={icon('download')} />
      </button>
      <div className="ctx-menu db-view-export-menu" id="dbExportMenu" role="menu" hidden={!open}>
        {DbExport.formats().map((f) => (
          <button key={f.format} type="button" className="ctx-menu-item" role="menuitem" data-format={f.format}
            onClick={() => {
              setOpen(false);
              void DbExport.download(f.format);
            }}>
            <span className="ctx-menu-icon" dangerouslySetInnerHTML={icon(f.icon)} /><span>{f.label}</span>
          </button>
        ))}
      </div>
    </div>
  );
}

/** 편집기 — 처음엔 글자만 받는 칸이고, Monaco 가 실리면 그 자리를 이어받는다(DbSqlPane). */
function SqlPane() {
  const pane = useRef<HTMLElement>(null);
  const input = useRef<HTMLElement>(null);
  const fallback = useRef<HTMLPreElement>(null);
  const monacoHost = useRef<HTMLDivElement>(null);
  const grip = useRef<HTMLDivElement>(null);
  const dragging = useRef(false);

  useLayoutEffect(() => {
    if (monacoHost.current) monacoHost.current.hidden = !DbSqlPane.editor;
    DbSqlPane.attach({ pane: pane.current, input: input.current, fallback: fallback.current, monacoHost: monacoHost.current });
    if (DbSqlPane.currentKey != null && !DbSqlPane.hidden) DbSqlPane.ensureEditor();
    // 창이 줄어 pane 이 표 자리까지 먹으면 끌어 놓은 높이를 버린다 — 안 지우면 좁아진 화면에서 표가 사라진다.
    const cramped = () => {
      const el = pane.current;
      if (!el || !el.style.height) return;
      const avail = el.parentElement?.clientHeight || 0;
      if (parseFloat(el.style.height) > avail - 144) el.style.height = '';
    };
    window.addEventListener('resize', cramped);
    return () => {
      window.removeEventListener('resize', cramped);
      DbSqlPane.attach({ pane: null, input: null, fallback: null, monacoHost: null });
    };
  }, []);

  // 아래 테두리를 끌어 pane 높이를 조절한다. pointer capture — 커서가 아래 표 위로 빠르게 지나가도 끊기지 않게.
  const onGripDown = (e: PointerEvent<HTMLDivElement>) => {
    dragging.current = true;
    grip.current?.setPointerCapture?.(e.pointerId);
    grip.current?.classList.add('is-dragging');
    document.body.classList.add('is-sql-pane-resizing');
    e.preventDefault();
  };
  const onGripMove = (e: PointerEvent<HTMLDivElement>) => {
    if (!dragging.current || !pane.current) return;
    const top = pane.current.getBoundingClientRect().top;
    pane.current.style.height = `${Math.max(0, e.clientY - top)}px`;
  };
  const onGripEnd = (e: PointerEvent<HTMLDivElement>) => {
    if (!dragging.current) return;
    dragging.current = false;
    grip.current?.releasePointerCapture?.(e.pointerId);
    grip.current?.classList.remove('is-dragging');
    document.body.classList.remove('is-sql-pane-resizing');
  };

  return (
    <aside className="db-sql-pane" id="dbSqlPane" ref={pane} hidden={DbSqlPane.hidden}>
      <div className="db-sql-grip" id="dbSqlGrip" ref={grip} role="separator" aria-orientation="horizontal"
        aria-label={t('chat_page.data.resizeEditor')}
        onPointerDown={onGripDown} onPointerMove={onGripMove} onPointerUp={onGripEnd} onPointerCancel={onGripEnd} />
      <pre className="db-sql-input" id="dbSqlEditor" ref={fallback}>
        <code id="dbSqlInput" ref={input} className="hljs language-sql" contentEditable suppressContentEditableWarning
          spellCheck={false} data-placeholder="SELECT * FROM ..." data-testid="sql-input"
          onKeyDown={(e) => {
            // Ctrl+Enter / Cmd+Enter 로 실행. Enter 만으로 실행하면 여러 줄 쿼리를 못 쓴다.
            if ((e.ctrlKey || e.metaKey) && e.key === 'Enter') {
              e.preventDefault();
              void DbSqlPane.run();
            }
          }}
          // contenteditable 은 붙여넣기를 HTML 로 받는다 — 서식·태그가 SQL 에 섞이지 않게 평문만 넣는다.
          onPaste={(e: ClipboardEvent<HTMLElement>) => {
            e.preventDefault();
            document.execCommand('insertText', false, e.clipboardData?.getData('text/plain') || '');
          }}
          onInput={() => DbSqlPane.typed()}
          // 타이핑 중엔 하이라이팅을 다시 걸지 않는다(캐럿이 튄다) — 포커스가 빠질 때 한 번 맞춘다.
          onBlur={() => DbSqlPane.highlight()}
          onFocus={() => DbSqlPane.ensureEditor()}
          onPointerDown={() => DbSqlPane.ensureEditor()} />
      </pre>
      <div className="db-sql-monaco" id="dbSqlMonaco" ref={monacoHost}>
        <span className="db-sql-monaco-placeholder" aria-hidden="true" hidden={!DbSqlPane.placeholderShown}
          style={{ left: `${DbSqlPane.placeholderLeft}px` }}>{t('chat_page.data.editorPlaceholder')}</span>
      </div>
      <div className="db-sql-statusbar">
        <span className={cx('db-sql-status', DbSqlPane.statusError && 'is-error')} id="dbSqlStatus"
          title={DbSqlPane.statusTooltip}>{DbSqlPane.status}</span>
      </div>
    </aside>
  );
}

/** 답이 낸 결과를 다시 받지 못한 자리 — 까닭과, 이 사람이 이 문장을 돌릴 수 있으면 [다시 실행]. */
function UnreadResult({ reason, rows, more }: { reason: string; rows: number | null; more: boolean }) {
  const canRun = !DbSqlPane.hidden && DbSqlPane.runnable;
  const parts = [
    rows != null && tn(more ? 'chat_db.dbTableView.unreadRowsMore' : 'chat_db.dbTableView.unreadRows', rows.toLocaleString()),
    t(canRun ? 'chat_db.dbTableView.unreadRerunHint' : 'chat_db.dbTableView.unreadAskHint'),
  ];
  return (
    <EmptyState className="db-view-unread" data-testid="db-view-unread">
      <h3>{t('chat_db.dbTableView.unreadTitle')}</h3>
      {reason && <p>{reason}</p>}
      <p>{parts.filter(Boolean).join(' ')}</p>
      {canRun && (
        <Button variant="primary" size="sm" busy={DbSqlPane.running} onClick={() => void DbSqlPane.run()} data-testid="db-view-rerun">
          {t('chat_db.dbTableView.unreadRerun')}
        </Button>
      )}
    </EmptyState>
  );
}

/** 결과 표의 자리 — 표·컬럼 정보 표·문구 하나·다시 받지 못한 결과·오류 중 하나. 바닥 근처에서 다음 쪽을 당긴다. */
function TableBody() {
  const body = DbTableView.body;
  const onScroll = (e: { currentTarget: HTMLDivElement }) => {
    const el = e.currentTarget;
    const remaining = el.scrollHeight - el.scrollTop - el.clientHeight;
    if (remaining < LOAD_MORE_THRESHOLD_PX) void DbTableView.loadMore();
  };
  return (
    <div className="db-view-body" id="dbViewBody" onScroll={onScroll} data-testid="db-view-body">
      {body.kind === 'message' && <div className="db-view-placeholder">{body.text}</div>}
      {body.kind === 'loading' && <div className="db-view-placeholder"><Loading /></div>}
      {body.kind === 'unread' && <UnreadResult reason={body.reason} rows={body.rows} more={body.more} />}
      {body.kind === 'error' && (
        <div className="db-view-error">
          <div className="db-view-error-title">{body.title}</div>
          <div className="db-view-error-message">{body.message}</div>
        </div>
      )}
      {body.kind === 'grid' && (
        <>
          <DbGrid key={DbTableView.token} columns={DbTableView.columns} rows={DbTableView.rows}
            widths={DbTableView.columnWidths} onWidths={(widths) => { DbTableView.columnWidths = widths; }} />
          <div className="db-view-footer" id="dbViewFooter">{DbTableView.footerLoading ? <Loading /> : DbTableView.footer}</div>
        </>
      )}
    </div>
  );
}

/** 작업 공간을 채울 것을 고르는 창 — 빈 편집기(SQL 자리가 있는 사람만)와 저장한 SQL. 표는 대화에서 에이전트에게 말해 연다. */
function WorkspaceListModal() {
  if (!WorkspaceList.isOpen()) return null;
  return (
    <Modal open onClose={() => WorkspaceList.close()} title={t('chat_page.workspace.list')} className="workspace-list-modal" scroll>
      <div className="workspace-list-modal__body">
        {!DbSqlPane.hidden && (
          <button type="button" className="new-tab-blank" id="workspaceListBlank" onClick={() => WorkspaceList.openBlank()}>
            <span className="new-tab-blank__icon" dangerouslySetInnerHTML={icon('plusLg')} />
            <span className="new-tab-blank__text">
              <span className="new-tab-blank__name">{t('chat_page.workspaceList.blank')}</span>
              <span className="new-tab-blank__hint">{t('chat_page.workspaceList.blank.hint')}</span>
            </span>
          </button>
        )}
        {SidebarSavedSql.available && <SavedSqlPanel />}
      </div>
    </Modal>
  );
}

/**
 * 목록 창의 「Saved SQL」 탭 — web_quvi sidebar-saved-sql.js·saved-sql-folders.js 가 그리던 DOM 그대로다. 
 */
function SavedSqlPanel() {
  const hidden = DbSqlPane.hidden;
  const search = t(hidden ? 'chat_conversation.workspaceList.searchSavedData' : 'chat_conversation.workspaceList.searchSavedSql');
  const state = SidebarSavedSql.state;
  const items = SidebarSavedSql.items;
  const visible = SidebarSavedSql.visible();
  const filtered = !!SidebarSavedSql.filter;
  const groupAt = (target: EventTarget | null): string | null => {
    const el = target instanceof Element ? target.closest('[data-saved-folder]') : null;
    return el ? el.getAttribute('data-saved-folder') : null;
  };
  return (
    <div className="sidebar-db-panel" data-db-panel="saved">
      <div className="sidebar-tables-filter-row">
        <input type="search" id="sidebarSavedSqlFilter" className="sidebar-tables-filter" autoComplete="off" placeholder={search}
          aria-label={search} defaultValue={SidebarSavedSql.filter} onChange={(e) => SidebarSavedSql.setFilter(e.target.value)} />
        {/* 폴더는 이 목록을 보는 사람의 것이다 — 남이 올린 공용 항목을 넣어도 남의 목록은 그대로다. */}
        <button type="button" className="sidebar-reports-newfolder" id="sidebarSavedSqlNewFolder" hidden={!SavedSqlFolders.readable}
          title={t('chat_page.reportList.newFolder')} aria-label={t('chat_page.reportList.newFolder')}
          onClick={() => void SavedSqlFolders.create()}>{t('chat_page.reportList.newFolder')}</button>
      </div>
      {/* 목록 전체에 걸리는 안내 — 행 권한을 쓰는 범위에서만 뜬다. */}
      {SidebarSavedSql.accessRulesInUse && (
        <div className="sidebar-saved-note" id="sidebarSavedSqlNote">{t('chat_db.sidebarSavedSql.accessNote')}</div>
      )}
      <div className="sidebar-reports-list" id="sidebarSavedSqlList" data-testid="saved-sql-list"
        onDragOver={(e) => {
          if (SavedSqlFolders.dragOver(groupAt(e.target))) {
            e.preventDefault();
            e.dataTransfer.dropEffect = 'move';
          }
        }}
        onDragLeave={(e) => {
          if (!(e.relatedTarget instanceof Node) || !e.currentTarget.contains(e.relatedTarget)) SavedSqlFolders.dragOver(null);
        }}
        onDrop={(e) => {
          e.preventDefault();
          SavedSqlFolders.drop(groupAt(e.target));
        }}
        onDragEnd={() => SavedSqlFolders.endDrag()}>
        {state.kind === 'loading' && <div className="sidebar-reports-empty"><Loading /></div>}
        {state.kind === 'failed' && <div className="sidebar-reports-empty">{SidebarSavedSql.failedText()}</div>}
        {state.kind === 'ready' && items.length === 0 && (
          // 저장 버튼은 결과 위 액션 바에 있다 — 한 번도 안 눌러 본 사람에게는 그 기능이 있다는 것 자체가 안 보이므로 빈 목록이 알린다.
          <>
            <div className="sidebar-reports-empty">{SidebarSavedSql.emptyText()}</div>
            <SavedSqlGroups list={[]} filtered={false} />
          </>
        )}
        {state.kind === 'ready' && items.length > 0 && visible.length === 0 && (
          <div className="sidebar-reports-empty">{t('chat_db.sidebarSavedSql.noMatch')}</div>
        )}
        {state.kind === 'ready' && visible.length > 0 && <SavedSqlGroups list={visible} filtered={filtered} />}
      </div>
    </div>
  );
}

/** 폴더 머리 아래로 묶는다. 폴더가 없으면 행만 받은 순서 그대로 — 머리도, 행의 폴더 버튼도, 끌기도 없다. */
function SavedSqlGroups({ list, filtered }: { list: SavedSqlItem[]; filtered: boolean }) {
  if (SavedSqlFolders.folders().length === 0) {
    return <>{list.map((item) => <SavedSqlRow key={item.id} item={item} folders={false} />)}</>;
  }
  const shut = SavedSqlFolders.collapsed();
  return (
    <>
      {SavedSqlFolders.groupsOf(list, filtered).map((group) => {
        const open = !shut.has(group.id);
        return (
          <Fragment key={`g-${group.id}`}>
            <SavedSqlFolderHead id={group.id} name={group.name} count={group.count} open={open}
              folder={SavedSqlFolders.folderOf(group.id)} />
            {/* 접힌 폴더는 행을 아예 만들지 않는다. */}
            {open && group.rows.map((item) => <SavedSqlRow key={item.id} item={item} folders group={group.id} />)}
          </Fragment>
        );
      })}
    </>
  );
}

/** 폴더 머리 — `.sidebar-report-item` 을 달지 않는다(그 행을 누르면 창이 닫힌다). 머리 어디를 눌러도 접힌다. */
function SavedSqlFolderHead({ id, name, count, open, folder }:
  { id: string; name: string; count: number; open: boolean; folder: Folder | undefined }) {
  const toggleLabel = t(open ? 'chat_report.sidebarReports.collapse' : 'chat_report.sidebarReports.expand');
  return (
    <div className={cx('sidebar-reports-group sidebar-saved-folder', SavedSqlFolders.dropTarget === id && 'is-drop-target')}
      data-saved-folder={id} onClick={() => SavedSqlFolders.toggle(id, open)}>
      <button type="button" data-looks="keeps" aria-describedby={`saved-folder-${id}`} className={cx('sidebar-reports-group-toggle', open && 'is-open')} aria-expanded={open} title={toggleLabel}
        aria-label={toggleLabel} onClick={(e) => {
          e.stopPropagation();
          SavedSqlFolders.toggle(id, open);
        }} dangerouslySetInnerHTML={icon('chevronRight')} />
      <span id={`saved-folder-${id}`} className="sidebar-reports-group-name" title={name}>{name}</span>
      <span className="sidebar-reports-group-count">{count}</span>
      {id !== NO_FOLDER && folder && (
        <button type="button" className="sidebar-reports-group-action" aria-haspopup="menu"
          title={tn('chat_db.sidebarSavedSql.folder.actions', name)} aria-label={tn('chat_db.sidebarSavedSql.folder.actions', name)}
          onClick={(e) => {
            e.stopPropagation();
            SavedSqlFolders.openFolderMenu(e.currentTarget, folder);
          }} dangerouslySetInnerHTML={icon('more')} />
      )}
    </div>
  );
}

/**
 * 행 하나 — 고치고 지우는 것은 소유자뿐이라 남의 공용에는 그 버튼이 붙지 않는다. 공유 축은 자리 하나로 말한다: 공용이면 상시 배지(운영자
 * 에게는 내리는 버튼), 아니면 운영자의 내 것에만 공유 버튼. 누르는 것은 quvi-data 의 도구를 부를 뿐이고, 쓰이는 것은 그 물음에 승인했을 때다.
 */
function SavedSqlRow({ item, folders, group }: { item: SavedSqlItem; folders: boolean; group?: string }) {
  const owner = item.sharedBy ? tn('chat_db.sidebarSavedSql.sharedBy', item.sharedBy) : '';
  const manager = SidebarSavedSql.mayShare;
  const id = String(item.id);
  const stop = (e: { stopPropagation: () => void }) => e.stopPropagation();
  const pick = () => WorkspaceList.pickSaved(item);
  return (
    <div role="button" tabIndex={0} data-saved-sql-id={id} data-saved-folder={group} draggable={folders || undefined}
      className={cx('sidebar-report-item sidebar-saved-item', item.id === SidebarSavedSql.activeId && 'active',
        SavedSqlFolders.drag?.id === id && 'is-dragged')}
      onClick={pick}
      onKeyDown={(e) => {
        if (e.target !== e.currentTarget) return;
        if (e.key === 'Enter' || e.key === ' ') {
          e.preventDefault();
          pick();
        }
      }}
      onDragStart={(e) => {
        if (!folders) return;
        SavedSqlFolders.dragStart(id);
        e.dataTransfer.effectAllowed = 'move';
        // Firefox 는 실린 데이터가 없으면 끌기를 시작하지 않는다.
        e.dataTransfer.setData('text/plain', item.title || id);
      }}>
      <span className="sidebar-report-item-title" title={SidebarSavedSql.tooltipOf(item)}>{item.title}</span>
      {folders && (
        <button type="button" className="sidebar-report-item-folder" aria-haspopup="menu" title={SavedSqlFolders.folderLabel(id)}
          aria-label={`${item.title || ''} ${SavedSqlFolders.folderLabel(id)}`}
          onClick={(e) => {
            stop(e);
            SavedSqlFolders.openPicker(e.currentTarget, id);
          }} dangerouslySetInnerHTML={icon('folder')} />
      )}
      {item.shared && manager && (
        <button type="button" className="sidebar-saved-badge sidebar-saved-badge-action"
          title={tn('chat_db.sidebarSavedSql.clickToUnshare', owner || t('chat_db.sidebarSavedSql.sharedInScope'))}
          onClick={(e) => {
            stop(e);
            void SidebarSavedSql.toggleShare(item);
          }} dangerouslySetInnerHTML={icon('users')} />
      )}
      {item.shared && !manager && (
        <span className="sidebar-saved-badge" title={owner || t('chat_db.sidebarSavedSql.sharedInScope')}
          dangerouslySetInnerHTML={icon('users')} />
      )}
      {!item.shared && manager && item.mine !== false && (
        <button type="button" className="sidebar-report-item-share" title={t('chat_db.sidebarSavedSql.share')}
          aria-label={t('chat_db.sidebarSavedSql.share')}
          onClick={(e) => {
            stop(e);
            void SidebarSavedSql.toggleShare(item);
          }} dangerouslySetInnerHTML={icon('users')} />
      )}
      {item.mine !== false && (
        <>
          <button type="button" className="sidebar-report-item-rename" title={t('chat_db.sidebarSavedSql.rename')}
            aria-label={t('chat_db.sidebarSavedSql.rename')}
            onClick={(e) => {
              stop(e);
              void SidebarSavedSql.rename(item);
            }} dangerouslySetInnerHTML={icon('edit')} />
          <button type="button" className="sidebar-report-item-delete" title={t('chat_db.sidebarSavedSql.delete')}
            aria-label={t('chat_db.sidebarSavedSql.delete')}
            onClick={(e) => {
              stop(e);
              void SidebarSavedSql.remove(item);
            }} dangerouslySetInnerHTML={icon('x')} />
        </>
      )}
    </div>
  );
}

/** web_quvi PromptDialog — 이름 하나를 받는 창. 저장을 창 안에서 돌려 저장되지 않으면 사유를 바닥 줄에 띄운 채 친 값을 든다. */
function NamePromptDialog() {
  const p = NamePrompt.current;
  if (!p) return null;
  return (
    <Modal open onClose={() => NamePrompt.cancel()} title={p.title} className="name-prompt" message={p.error} messageTone={p.errorTone}
      footer={(
        <>
          <Button variant="secondary" size="sm" disabled={p.saving} onClick={() => NamePrompt.cancel()}>{t('part.cancel')}</Button>
          <Button variant="primary" size="sm" busy={p.saving} disabled={!p.text.trim()} onClick={() => void NamePrompt.confirm()}>
            {p.confirmLabel}
          </Button>
        </>
      )}>
      <form onSubmit={(e) => {
        e.preventDefault();
        void NamePrompt.confirm();
      }}>
        <FormGroup label={<span className="name-prompt__text">{p.prompt}</span>} htmlFor="namePromptInput">
          <input id="namePromptInput" type="text" value={p.text} placeholder={p.placeholder} disabled={p.saving}
            onChange={(e) => NamePrompt.type(e.target.value)} data-testid="name-prompt-input" />
        </FormGroup>
      </form>
    </Modal>
  );
}

/**
 * quvi-data 가 쓰기 전에 사람에게 묻는 창(elicitation) — 글은 quvi-data 가 그 사람의 언어로 쓴 그대로다. [승인] 만 쓰게 한다: 화면의
 * 단추를 누른 것은 이 물음을 부른 것일 뿐이다. [거절] 은 사유와 함께 quvi-data 에 거절로 가고, 창을 닫으면 답하지 않은 것이다.
 */
function ScreenAskDialog() {
  const asking = ScreenAsk.current;
  if (!asking) return null;
  return <ScreenAskForm key={asking.pending.id} />;
}

function ScreenAskForm() {
  const pending = ScreenAsk.current!.pending;
  const properties = pending.requestedSchema?.properties ?? {};
  const choice = properties.choice;
  const fields = Object.entries(properties).filter(([name, p]) => name !== 'choice' && (p.type ?? 'string') === 'string');
  const [values, setValues] = useState<Record<string, string>>(
    () => Object.fromEntries(fields.map(([name, p]) => [name, p.default ?? ''])));
  const offers = (value: string) => (choice?.enum ?? []).includes(value);
  const filled = () => Object.fromEntries(Object.entries(values).filter(([, v]) => v.trim()));
  const approve = () => ScreenAsk.answer({ action: 'accept', content: { ...filled(), ...(choice ? { choice: APPROVE } : {}) } });
  const decline = () => (offers(DECLINE)
    ? ScreenAsk.answer({ action: 'accept', content: { ...filled(), choice: DECLINE } })
    : ScreenAsk.answer({ action: 'decline' }));
  return (
    <Modal open onClose={() => ScreenAsk.answer({ action: 'cancel' })} title={t('screenAsk.title')} className="screen-ask"
      footer={(
        <>
          <Button variant="secondary" size="sm" onClick={decline} data-testid="screen-ask-decline">{t('screenAsk.decline')}</Button>
          <Button variant="primary" size="sm" onClick={approve} disabled={!!choice && !offers(APPROVE)}
            data-testid="screen-ask-approve">{t('screenAsk.approve')}</Button>
        </>
      )}>
      <p className="screen-ask__message" data-testid="screen-ask-message">{pending.message}</p>
      {fields.map(([name, p]) => (
        <FormGroup key={name} label={p.title || t('screenAsk.reason')} htmlFor={`screenAsk-${name}`}>
          <input id={`screenAsk-${name}`} type="text" value={values[name] ?? ''} data-testid={`screen-ask-${name}`}
            onChange={(e) => setValues((v) => ({ ...v, [name]: e.target.value }))} />
        </FormGroup>
      ))}
    </Modal>
  );
}
