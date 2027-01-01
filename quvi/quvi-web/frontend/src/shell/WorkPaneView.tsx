import { useEffect, useRef, useState, type MouseEvent, type UIEvent } from 'react';
import { t } from '../i18n';
import { Button } from '../components/Button';
import { cx } from '../components/cx';
import { Icon } from '../components/Icon';
import { Loading } from '../components/Loading';
import { isUnread } from '../session/readMark';
import { NEW_CONVERSATION_PATH, sessionPath } from '../session/SessionList';
import type { SessionSummary } from '../session/types';
import { WorkLine, workStateOf } from '../session/WorkLine';
import { foundIn, formatRunTime, SEARCH_DEBOUNCE_MS, searchTermOf, type Found } from './history';
import { useFold } from './fold';
import { useHome } from './home';
import { navigate } from './router';
import type { WorkList } from './useSessions';
import { useFramePart } from '../screen/frame';
import { openWorkPane, useWorkPane } from './workPane';
import './work-pane.css';

/** 도는 세션의 「지금 하는 일」은 목록 신호로 오지 않는다 — 하나라도 도는 동안만 이 사이로 다시 읽는다. */
const DOING_MS = 5000;

// 작업창의 폭에서 한 줄에 드는 글(로마자 글자 수)과, 걸린 말 앞에 남길 글 — 맡긴 일은 이름표가 자리를 먼저 쓴다.
const TITLE_ROOM = 28;
const TITLE_LEAD = 14;
const TASK_ROOM = 20;
const TASK_LEAD = 8;

function Marked({ found }: { found: Found }) {
  return <>{found.before}<mark className="work-row__hit">{found.hit}</mark>{found.after}</>;
}

/**
 * 작업창 — 사이드바와 대화 사이에 서는 내 AI 세션의 목록. 줄을 누르면 목록은 그대로 있고 오른쪽만 그 세션으로 바뀐다. 폰에서는
 * 화면을 덮고, 고르면 닫힌다.
 */
export function WorkPane({ path, list }: { path: string; list: WorkList }) {
  const pane = useWorkPane();
  const delegating = useHome().kind === 'chat';
  const [query, setQuery] = useState(list.term);
  const [tooShort, setTooShort] = useState(false);
  const input = useRef<HTMLInputElement>(null);
  const timer = useRef<ReturnType<typeof setTimeout> | undefined>(undefined);
  const asked = useRef(0);

  useEffect(() => () => clearTimeout(timer.current), []);
  useEffect(() => {
    if (pane.focusAsked === asked.current) return;
    asked.current = pane.focusAsked;
    input.current?.focus();
  }, [pane.focusAsked]);

  const running = (list.rows ?? []).some((row) => workStateOf(row) === 'running');
  const { refresh } = list;
  useEffect(() => {
    if (!running) return;
    const poll = setInterval(() => { if (document.visibilityState !== 'hidden') refresh(); }, DOING_MS);
    return () => clearInterval(poll);
  }, [running, refresh]);

  function close() {
    clearTimeout(timer.current);
    list.setTerm('');
    openWorkPane(false);
  }

  function onSearch(value: string) {
    setQuery(value);
    const next = searchTermOf(value);
    setTooShort(next.tooShort);
    clearTimeout(timer.current);
    if (next.term === list.term) return;
    timer.current = setTimeout(() => list.setTerm(next.term), SEARCH_DEBOUNCE_MS);
  }

  function onScroll(e: UIEvent<HTMLDivElement>) {
    const { scrollTop, scrollHeight, clientHeight } = e.currentTarget;
    if ((scrollTop + clientHeight) / scrollHeight >= 0.9 && list.hasMore) list.more();
  }

  // 폰에서는 덮은 목록이 고른 대화를 가린다 — 고르면 닫힌다.
  const picked = () => { if (pane.phone) close(); };

  function openRow(e: MouseEvent<HTMLDivElement>, href: string) {
    if ((e.target as Element).closest('button')) return;
    if (e.metaKey || e.ctrlKey || e.shiftKey || e.altKey) return;
    if (!(e.target as Element).closest('a')) navigate(href);
    picked();
  }

  function row(c: SessionSummary) {
    const href = sessionPath(c.id);
    const titled = (c.title ?? '').trim() !== '';
    const name = titled ? c.title! : [t('session.untitled'), formatRunTime(c.createdAt)].filter(Boolean).join(' · ');
    const on = path === href;
    const unread = isUnread(c) && !on;
    const inTitle = titled ? foundIn(name, list.term, TITLE_ROOM, TITLE_LEAD) : null;
    const task = (c.task ?? '').trim();
    const inTask = inTitle === null ? foundIn(task, list.term, TASK_ROOM, TASK_LEAD) : null;
    return (
      <div key={c.id} className={cx('work-row', on && 'active', unread && 'work-row--unread')} data-session-id={c.id} onClick={(e) => openRow(e, href)}>
        <div className="work-row__main">
          <div className="work-row__head">
            <a className={cx('work-row__title', !titled && 'work-row__title--untitled')} href={href} title={name}
              aria-label={inTitle ? name : undefined} translate={titled ? 'yes' : 'no'} aria-current={on ? 'page' : undefined}
              data-testid={`work-${c.id}`}>{inTitle ? <Marked found={inTitle} /> : name}</a>
            {unread && <span className="work-row__dot" role="img" aria-label={t('work.unread')} />}
          </div>
          {inTask && (
            <div className="work-row__task" title={task} data-testid={`work-task-${c.id}`}>{t('work.foundInTask')} <Marked found={inTask} /></div>
          )}
          <WorkLine work={c} />
        </div>
        <div className="work-row__actions">
          <button type="button" className={cx('work-row__action', c.pinned && 'is-pinned')} aria-pressed={c.pinned === true}
            title={t(c.pinned ? 'work.unpin' : 'work.pin')} aria-label={t(c.pinned ? 'work.unpinOf' : 'work.pinOf', { name })}
            onClick={() => list.togglePin(c)}>
            <Icon name="pin" fill={c.pinned ? 'currentColor' : 'none'} />
          </button>
          <button type="button" className="work-row__action work-row__action--delete" title={t('part.delete')}
            aria-label={t('work.deleteOf', { name })} onClick={() => list.remove(c)}>
            <Icon name="trash" />
          </button>
        </div>
      </div>
    );
  }

  const rows = list.rows;
  return (
    <aside className="work-pane" id="workPane" aria-label={t('work.pane')} data-testid="work-pane">
      <div className="work-pane__head">
        <div className="work-pane__search">
          <Icon name="search" />
          <input type="search" id="workSearch" ref={input} value={query} autoComplete="off" placeholder={t('work.search')}
            aria-label={t('work.search.label')} onChange={(e) => onSearch(e.target.value)} />
        </div>
        <a className="work-pane__btn" href={NEW_CONVERSATION_PATH} data-testid="work-new" aria-label={t('work.new')}
          data-tooltip={t('work.new')} data-tooltip-pos="bottom" onClick={picked}><Icon name="plusLg" /></a>
        <button type="button" className="work-pane__btn" data-testid="work-pane-close" aria-label={t('work.close')}
          data-tooltip={t('work.close')} data-tooltip-pos="left" onClick={close}><Icon name="close" /></button>
      </div>
      {tooShort && <p className="work-pane__hint">{t('work.search.tooShort')}</p>}
      <div className="work-pane__body" onScroll={onScroll} data-testid="work-list">
        {rows?.map(row)}
        {rows !== null && rows.length === 0 && (list.failed ? (
          <div className="work-pane__empty">
            <p>{t('work.loadFailed')}</p>
            <Button size="sm" variant="dark" onClick={list.retry}>{t('work.retry')}</Button>
          </div>
        ) : (
          <div className="work-pane__empty"><p>{t(list.term ? 'work.noResults' : delegating ? 'work.empty.delegated' : 'work.empty')}</p></div>
        ))}
        {(rows === null || list.loadingMore) && <Loading center />}
      </div>
    </aside>
  );
}

// 폰의 작업창은 화면을 덮으므로 자리를 넓히지 않고 옆에서 밀려온다.
const unfoldPane = (slot: HTMLElement, phone: boolean) => (phone
  ? { target: slot.firstElementChild as HTMLElement, shut: { transform: 'translateX(-100%)' }, full: { transform: 'none' } }
  : { target: slot, shut: { width: '0px' }, full: { width: `${slot.offsetWidth}px` } });

/** 작업창의 자리 — 여닫을 때 사이드바처럼 폭이 움직이고, 목록은 다 접힌 뒤에 걷힌다. */
export function WorkPaneSlot({ path, list }: { path: string; list: WorkList }) {
  const pane = useWorkPane();
  const fold = useFold<HTMLDivElement>(pane.open, (slot) => unfoldPane(slot, pane.phone));
  useFramePart('work_pane', pane.open ? 'open' : 'closed', (way) => {
    if (way === 'closed') list.setTerm('');
    openWorkPane(way === 'open');
  });
  if (!fold.shown) return null;
  return <div ref={fold.ref} className="work-pane-slot" inert={!pane.open}><WorkPane path={path} list={list} /></div>;
}

// 단추가 한 번에 사라지면 머리의 제목이 튄다 — 머리의 간격까지 함께 접는다.
const unfoldButton = (button: HTMLElement) => ({
  target: button,
  shut: { width: '0px', paddingInline: '0px', borderInlineWidth: '0px', marginRight: `-${getComputedStyle(button.parentElement!).columnGap}`, opacity: 0 },
  full: { width: `${button.offsetWidth}px`, marginRight: '0px', opacity: 1 },
});

/** 대화 화면 머리의 작업창 단추 — 작업창이 열려 있는 동안에는 없다. */
export function WorkPaneButton({ unread }: { unread: boolean }) {
  const closed = !useWorkPane().open;
  const fold = useFold<HTMLButtonElement>(closed, unfoldButton);
  if (!fold.shown) return null;
  return (
    <button ref={fold.ref} inert={!closed} type="button" className="work-pane-button" data-testid="open-work-pane" onClick={() => openWorkPane(true)}
      aria-label={unread ? t('work.openUnread') : undefined}>
      <Icon name="listTodo" />
      <span>{t('work.pane')}</span>
      {unread && <span className="work-pane-button__dot" aria-hidden data-testid="work-pane-dot" />}
    </button>
  );
}
