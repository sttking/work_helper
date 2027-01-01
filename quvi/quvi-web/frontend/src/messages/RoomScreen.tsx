import { Fragment, useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react';
import { t } from '../i18n';
import { confirmDialog } from '../components/ConfirmDialog';
import { Button } from '../components/Button';
import { cx } from '../components/cx';
import { EmptyState } from '../components/EmptyState';
import { Icon } from '../components/Icon';
import { Loading, LoadFailed } from '../components/Loading';
import { useTopLoading } from '../components/topLoading';
import { Menu, type MenuEntry } from '../components/Menu';
import { Pill } from '../components/Pill';
import { showAlert } from '../components/Toast';
import { MyContextStatus } from '../custom-context/MyContextStatus';
import { useIssuedCards } from '../session/issued';
import { useHoldsUnsent } from '../desktop/unsent';
import { composerOffers, decide, interruptWorkflow, offersBefore, shareWorkflow, stopTool, type ComposerOffers } from '../session/api';
import type { Held } from '../session/chat/attachments';
import { draftOf, useDraft } from '../session/chat/drafts';
import { plainTags } from '../session/chat/personTags';
import { useChatKeybindings } from '../session/chat/keybindings';
import { QuestionInput } from '../session/chat/QuestionInput';
import { ScrollDownButton } from '../session/chat/ScrollDownButton';
import { agentsMark } from '../screen/closed';
import { useTellScreen } from '../screen/situation';
import { useScreenWords } from '../session/chat/screenText';
import { useScrollFollow } from '../session/chat/scroll';
import { useUnderComposer } from '../session/chat/underComposer';
import { describeFailure } from '../session/failure';
import { withBackground, type Row } from '../session/reducer';
import { SaidMark } from '../session/Said';
import { ToolCard } from '../session/ToolCard';
import type { Member, ToolCallEntry } from '../session/types';
import { useNow } from '../session/useSession';
import { WorkLog } from '../session/WorkLog';
import { navigate } from '../shell/router';
import { dayOf, useTimePrefs } from '../time';
import {
  downloadRoomFile, editMessage, framePath, leaveRoom, readRoomFile, readRoomPreview, reactMessage, recallMessage, roomFailure, say, setAgentsRead, uploadFailure, uploadRoomFile, type RoomDetail, type RoomFile,
  type RoomMessage, type RoomQuote,
} from './api';
import { MESSAGES_PATH } from './paths';
import { quoteLine } from './ReplyQuote';
import { RoomFace } from './RoomFace';
import { NameDialog, NoticeDialog, PagePanel, PeopleDialog, type OpenFile } from './RoomPanels';
import { RoomTurn } from './RoomTurn';
import { eventText, MyWords, TheirWords } from './RoomWords';
import { useNoticeManager } from './useNoticeManager';
import { useRoom, useRoomRead, useRoomTurn } from './useRoom';
import { dayLine } from './when';

/** 맨 위에 이만큼 가까워지면 앞쪽을 이어 읽는다. */
const NEAR_TOP_PX = 200;
/** 찾은 말까지 거슬러 읽는 쪽의 상한 — 그보다 앞이면 방만 연다. */
const REACH_PAGES = 40;

/** 아직 보내지 않은 답장이 보일 원본 — 서버가 답장에 싣는 것과 같은 모양이다. */
function quoteOf(m: RoomMessage): RoomQuote {
  const line = plainTags(m.text ?? '').split('\n').find((l) => l.trim() !== '');
  return { id: m.id, authorName: m.authorName, text: line?.trim(), files: m.files?.length || undefined };
}

type Dialog = 'people' | 'name' | 'notice';

/** 방 하나 — 1:1, 단체, 공지가 같은 모양이다. */
export function RoomScreen({ id, me }: { id: string; me?: string }) {
  const view = useRoom(id);
  const { room } = view;
  useTopLoading(room === null, room === 'failed');
  if (room === null) return <section className="chat-pane rooms"><Loading center /></section>;
  if (room === 'gone' || room === 'failed') {
    return (
      <section className="chat-pane rooms">
        <EmptyState>
          {room === 'gone' ? <p>{t('rooms.error.notFound')}</p> : <LoadFailed detail={t('rooms.open.failed')} />}
          <a href={MESSAGES_PATH}>{t('rooms.toList')}</a>
        </EmptyState>
      </section>
    );
  }
  return <Room room={room} view={view} me={me} />;
}

function Room({ room, view, me }: { room: RoomDetail; view: ReturnType<typeof useRoom>; me?: string }) {
  const { id } = room;
  const { messages, hasOlder, loadingOlder, loadOlder, refresh } = view;
  const prefs = useTimePrefs();
  const manager = useNoticeManager();
  const [dialog, setDialog] = useState<Dialog | null>(null);
  const [page, setPage] = useState<OpenFile | null>(null);
  const [logOpen, setLogOpen] = useState(false);
  const [offers, setOffers] = useState<ComposerOffers>(offersBefore);
  useEffect(() => {
    let live = true;
    composerOffers().then((got) => { if (live) setOffers(got); }, () => undefined);
    return () => { live = false; };
  }, []);

  const words = useScreenWords(undefined);
  useTellScreen(() => (room.agentsRead ? null : { view: { kind: 'other', name: t('rooms.agents.closed') } }));

  // ----- 말 보내기
  const [text, setText] = useDraft(id);
  const [attached, setAttached] = useState<RoomFile[]>([]);
  const [uploading, setUploading] = useState<Held[]>([]);
  useHoldsUnsent(attached.length > 0 || uploading.length > 0, true);
  const [sending, setSending] = useState<{ text: string; files: RoomFile[]; replyTo?: RoomQuote } | null>(null);
  const [replyId, setReplyId] = useState<string | null>(null);
  // 쓰는 사이 회수되거나 지워진 원본에는 답장하지 않는다 — 줄이 걷히고 그냥 말이 된다.
  const original = replyId === null ? undefined : messages.find((m) => m.id === replyId && !m.recalled);
  const input = useRef<HTMLTextAreaElement>(null);
  const submit = useRef<HTMLButtonElement>(null);
  /** 닿지 못한 보내기 — 같은 말을 다시 보내면 같은 id 로 가서 두 번 말하지 않는다. */
  const missed = useRef<{ words: string; key: string } | null>(null);

  // ----- 내가 부른 턴
  const [stopping, setStopping] = useState(false);
  const [stoppingTools, setStoppingTools] = useState<ReadonlySet<string>>(new Set());
  const running = room.turnAfter !== undefined;
  const turn = useRoomTurn(id, room.turnAfter, () => {
    setStopping(false);
    void refresh();
  });
  useEffect(() => { if (!running) setStopping(false); }, [running]);
  const issued = useIssuedCards(id);
  const turnId = turn.workflowId ?? [...turn.entries].reverse().find((r) => r.workflowId !== '')?.workflowId;
  const now = useNow(running);
  const shown = useMemo(() => new Set(messages.map((m) => m.id)), [messages]);

  useRoomRead(id, messages);

  // ----- 스크롤
  const body = useRef<HTMLDivElement>(null);
  const area = useRef<HTMLDivElement>(null);
  const column = useRef<HTMLDivElement>(null);
  useUnderComposer(body, area);
  const scroll = useScrollFollow(area, column, messages.length > 0);
  /** 앞쪽을 읽기 시작할 때 바닥에서 잰 거리 — 위에 붙은 만큼 보던 자리가 밀리지 않게 한다. */
  const fromBottom = useRef<number | null>(null);
  const older = () => {
    const el = area.current;
    if (el === null || !hasOlder || loadingOlder) return;
    fromBottom.current = el.scrollHeight - el.scrollTop;
    loadOlder();
  };
  const firstId = messages[0]?.id;
  const topId = useRef(firstId);
  useLayoutEffect(() => {
    const el = area.current;
    if (el !== null && fromBottom.current !== null && topId.current !== firstId) {
      el.scrollTop = el.scrollHeight - fromBottom.current;
      fromBottom.current = null;
    } else {
      scroll.follow();
    }
    topId.current = firstId;
  }, [messages, turn, sending, scroll.follow, firstId]);
  // 읽은 쪽이 화면보다 짧으면 굴릴 것이 없어 앞쪽을 부를 수 없다.
  useEffect(() => {
    const el = area.current;
    if (el !== null && el.clientHeight > 0 && el.scrollHeight <= el.clientHeight) older();
  }, [messages, loadingOlder]);

  // ----- 찾은 말로 가기
  const [target, setTarget] = useState(() => new URLSearchParams(window.location.search).get('at'));
  const [found, setFound] = useState<string | null>(null);
  const reached = useRef(0);
  useEffect(() => {
    if (target === null || loadingOlder) return;
    const at = column.current?.querySelector(`[data-message-id="${CSS.escape(target)}"]`);
    if (at) {
      setTarget(null);
      setFound(target);
      requestAnimationFrame(() => at.scrollIntoView?.({ block: 'center' }));
    } else if (hasOlder && reached.current < REACH_PAGES) {
      reached.current += 1;
      loadOlder();
    } else {
      setTarget(null);
    }
  }, [target, messages, loadingOlder, hasOlder]);

  async function act(run: () => Promise<unknown>, failed: (e: unknown) => string = roomFailure): Promise<boolean> {
    try {
      await run();
      return true;
    } catch (e) {
      showAlert(failed(e), 'error');
      return false;
    }
  }

  // 올리는 중에 뺀 카드 — 올라와도 말에 싣지 않는다.
  const cancelled = useRef(new WeakSet<Held>());

  async function attach(files: File[]) {
    const holds = files.map((f) => ({ name: f.name, size: f.size }));
    setUploading((prev) => [...prev, ...holds]);
    await Promise.all(files.map(async (file, i) => {
      await act(async () => {
        const kept = await uploadRoomFile(id, file);
        if (!cancelled.current.has(holds[i])) setAttached((prev) => [...prev, kept]);
      }, (e) => uploadFailure(e, file.name));
      setUploading((prev) => prev.filter((h) => h !== holds[i]));
    }));
  }

  async function send(raw: string) {
    const words = raw.trim();
    const files = attached;
    const replyTo = original;
    if ((words === '' && files.length === 0) || sending !== null) return;
    const content = JSON.stringify([words, files.map((f) => f.id), replyTo?.id]);
    const key = missed.current?.words === content ? missed.current.key : crypto.randomUUID();
    setSending({ text: words, files, replyTo: replyTo && quoteOf(replyTo) });
    setReplyId(null);
    setText('');
    setAttached([]);
    scroll.toSent();
    try {
      await say(id, words, files.map((f) => f.id), key, replyTo?.id);
      missed.current = null;
      await refresh();
    } catch (e) {
      missed.current = { words: content, key };
      showAlert(roomFailure(e), 'error');
      // 그 사이 새로 친 글은 지우지 않는다.
      const typed = draftOf(id);
      setText(typed.trim() === '' ? words : `${words}\n${typed}`);
      setAttached((prev) => [...files, ...prev]);
      if (replyTo !== undefined) {
        setReplyId((prev) => prev ?? replyTo.id);
        // 원본이 그 사이 사라져 거절됐으면 다시 읽은 방에서 줄이 걷힌다.
        void refresh();
      }
    }
    setSending(null);
  }

  function stop() {
    if (stopping) return;
    setStopping(true);
    void act(() => interruptWorkflow(id), describeFailure).then((ok) => { if (!ok) setStopping(false); });
  }
  useChatKeybindings({ input, submit, canStop: running && !stopping, onStop: stop });

  async function recall(m: RoomMessage) {
    const ok = await confirmDialog(t('rooms.recall.confirm'), { title: t('rooms.recall'), confirmLabel: t('rooms.recall'), danger: true });
    if (ok && await act(() => recallMessage(id, m.id))) void refresh();
  }

  async function leave() {
    const direct = room.kind === 'direct';
    const ok = await confirmDialog(t(direct ? 'rooms.remove.confirm' : 'rooms.leave.confirm'), {
      title: t(direct ? 'rooms.remove' : 'rooms.leave'), confirmLabel: t(direct ? 'rooms.remove' : 'rooms.leave'), danger: true,
    });
    if (ok && await act(() => leaveRoom(id))) navigate(MESSAGES_PATH, true);
  }

  async function agents() {
    // 닫으면 도는 턴이 멈춘다 — 그 자리에서 방 안의 모두에게 달라지는 일이라 한 번 묻는다.
    if (room.agentsRead && !await confirmDialog(t('rooms.agents.closeConfirm'), { title: t('rooms.agents.closed'), confirmLabel: t('rooms.agents.close') })) return;
    if (await act(() => setAgentsRead(id, !room.agentsRead))) void refresh();
  }

  const items: MenuEntry[] = [];
  if (room.kind === 'group') {
    items.push({ label: t('rooms.people.show'), onSelect: () => setDialog('people') }, { label: t('rooms.rename'), onSelect: () => setDialog('name') });
  }
  if (room.kind === 'notice' && manager) items.push({ label: t('rooms.notice.edit'), onSelect: () => setDialog('notice') });
  items.push({
    label: t('rooms.agents.closed'), desc: t(room.agentsRead ? 'rooms.agents.off' : 'rooms.agents.on'),
    disabled: !room.canChangeAgentAccess, onSelect: () => void agents(),
  });
  if (room.kind !== 'notice') {
    items.push('divider', { label: t(room.kind === 'direct' ? 'rooms.remove' : 'rooms.leave'), danger: true, onSelect: () => void leave() });
  }

  const openFile = (file: OpenFile) => { setLogOpen(false); setPage(file); };
  const files = {
    roomId: id,
    openFile: page?.id ?? null,
    onOpenFile: (file: RoomFile) => openFile({
      id: file.id, name: file.name, size: file.size, download: () => void act(() => downloadRoomFile(id, file)), save: () => downloadRoomFile(id, file),
      reads: { content: () => readRoomFile(id, file.id), preview: (range) => readRoomPreview(id, file.id, range), frame: () => framePath(id, file.id) },
    }),
  };
  const turnView = (running || turn.entries.length > 0 || issued.length > 0) && (
    <RoomTurn roomId={id} state={turn} workflowId={turnId} running={running} shown={shown} now={now} logOpen={logOpen}
      onLog={() => { setPage(null); setLogOpen((o) => !o); }} act={(run) => act(run, describeFailure)}
      openFile={page?.id ?? null} onOpenFile={openFile}
      decide={(confirmationId, ...rest) => decide(id, confirmationId, ...rest)} />
  );
  // 턴은 그것을 부른 말 아래에 선다 — 그 답이 설 자리다. 그 말이 아직 읽히지 않았으면 맨 아래다.
  const turnAfter = turnId === undefined ? undefined : [...messages].reverse().find((m) => m.workflowId === turnId)?.id;

  const reply = (m: RoomMessage) => {
    setReplyId(m.id);
    requestAnimationFrame(() => input.current?.focus());
  };
  const replies = (m: RoomMessage) => ({
    onReply: room.canWrite && m.type === 'message' && !m.recalled ? () => reply(m) : undefined,
    onOriginal: (to: string) => { reached.current = 0; setTarget(to); },
  });

  const renderTool = (row: Row) => {
    const tool = row.entry as ToolCallEntry;
    return (
      <ToolCard tool={tool} live={running && row.workflowId === turn.workflowId} signal={turn.signals[tool.id]} steps={turn.steps[tool.id]} now={now}
        stopping={stoppingTools.has(tool.id)} onStop={() => {
          setStoppingTools((prev) => new Set(prev).add(tool.id));
          void act(() => stopTool(id, tool.id), describeFailure).then((ok) => {
            if (!ok) setStoppingTools((prev) => new Set([...prev].filter((x) => x !== tool.id)));
          });
        }} />
    );
  };

  const members: Member[] = [
    ...(room.agentName === undefined ? [] : [{ kind: 'agent' as const, id: 'agent', name: room.agentName }]),
    ...(room.people ?? []).filter((p) => p.id !== me && !p.stopped && !p.messagesOff).map((p) => ({ ...p, kind: 'person' as const })),
  ];
  const other = room.kind === 'direct' ? room.people?.find((p) => p.id !== me) : undefined;

  return (
    <div className="cv cv--room" data-open={page !== null || logOpen} {...agentsMark(room.agentsRead)}>
      <section id="chatPane" className="chat-pane" aria-label={room.name}>
        <header className="chat-pane-header chat-pane-header--titled">
          <a className="cv-back" href={MESSAGES_PATH} data-testid="back-to-rooms" aria-label={t('rooms.toList')}
            data-tooltip={t('rooms.toList')} data-tooltip-pos="bottom"><Icon name="chevronLeft" /></a>
          <RoomFace id={id} kind={room.kind} name={room.name} personId={other?.id} />
          <h2 className="cv-title" title={room.name} translate="no">{room.name}</h2>
          {room.kind !== 'direct' && <span className="room-count" data-testid="room-size">{t('rooms.people', { n: room.size })}</span>}
          {!room.agentsRead && <Pill rounded data-testid="agents-closed">{t('rooms.agents.closed')}</Pill>}
          <span className="cv-grow" />
          <Menu items={items} />
        </header>
        <div className="chat-body" ref={body}>
          <div className="chat-message-area" ref={area} onScroll={(e) => { if (e.currentTarget.scrollTop < NEAR_TOP_PX) older(); }}>
            <div className="chat-message-container room-column" ref={column}>
              <div className="message-list" data-testid="room-messages">
                {hasOlder ? loadingOlder && <Loading center /> : room.keepDays !== undefined && (
                  <p className="room-keep" data-testid="room-keep">{t('rooms.keep', { n: room.keepDays })}</p>
                )}
                {messages.map((m, i) => {
                  const before = messages[i - 1];
                  const newDay = before === undefined || dayOf(before.at, prefs) !== dayOf(m.at, prefs);
                  const event = m.type === 'event' ? eventText(m) : null;
                  // 같은 사람이 이어서 한 말은 얼굴과 이름을 한 번만 쓴다.
                  const head = newDay || before.type !== m.type || before.authorId !== m.authorId;
                  return (
                    <Fragment key={m.id}>
                      {newDay && <SaidMark role="separator">{dayLine(m.at, prefs)}</SaidMark>}
                      {m.type === 'event' ? event !== null && <p className="room-event" data-testid="room-event">{event}</p> : (
                        <div data-message-id={m.id} className={cx(head && 'room-head', found === m.id && 'is-found')}>
                          {m.type === 'message' && m.mine
                            ? <MyWords message={m} {...files} {...replies(m)} onRecall={() => void recall(m)} onEdit={room.canWrite ? async (next) => {
                              const ok = await act(() => editMessage(id, m.id, next));
                              if (ok) void refresh();
                              return ok;
                            } : undefined} />
                            : <TheirWords message={m} head={head} named={room.kind !== 'direct'} {...files} {...replies(m)}
                              onReact={m.recalled ? undefined : (emoji, add) => void act(() => reactMessage(id, m.id, emoji, add)).then((ok) => { if (ok) void refresh(); })}
                              onShare={m.workflowId === undefined ? undefined : () => void act(() => shareWorkflow(id, m.workflowId!), describeFailure).then((ok) => { if (ok) void refresh(); })} />}
                        </div>
                      )}
                      {turnAfter === m.id && turnView}
                    </Fragment>
                  );
                })}
                {turnAfter === undefined && turnView}
                {sending !== null && (
                  <div className="room-head room-sending" data-testid="sending">
                    <MyWords message={{ id: 'sending', type: 'message', mine: true, text: sending.text, files: sending.files, replyTo: sending.replyTo, at: Date.now(), workflowId: '' }} {...files} />
                  </div>
                )}
              </div>
              <ScrollDownButton shown={scroll.shown} onClick={() => scroll.toBottomNow()} />
            </div>
          </div>
          {room.canWrite ? (
            <QuestionInput
              room={{ hint: t(room.kind === 'direct' ? 'rooms.say.direct' : 'rooms.say', { name: room.name }), whole: room.people !== undefined }}
              text={text}
              setText={setText}
              onSend={(expanded) => void send(expanded ?? text)}
              answering={original && (
                <div className="reply-bar" data-testid="reply-bar">
                  <span className="reply-bar__what">
                    <span>{original.mine ? t('rooms.reply.toMine') : t('rooms.reply.to', { name: original.authorName ?? t('session.author.unknown') })}</span>
                    <span className="reply-bar__line">{quoteLine(quoteOf(original))}</span>
                  </span>
                  <Button variant="icon" size="xs" square title={t('rooms.reply.cancel')} aria-label={t('rooms.reply.cancel')} data-testid="reply-cancel"
                    onClick={() => { setReplyId(null); input.current?.focus(); }}>
                    <Icon name="close" />
                  </Button>
                </div>
              )}
              empty={false}
              members={members}
              running={running}
              stopping={stopping}
              onStop={stop}
              canAttach={offers.attachments}
             
              attachmentLimits={offers.attachmentLimits}
              attached={attached}
              uploading={uploading}
              onAttach={(picked) => void attach(picked)}
              onCancelUpload={(held) => { cancelled.current.add(held); setUploading((prev) => prev.filter((h) => h !== held)); }}
              onDetach={(name) => setAttached((prev) => prev.filter((_, i) => i !== prev.findIndex((x) => x.name === name)))}
              inputRef={input}
              submitRef={submit}
              status={<MyContextStatus blank />}
              words={words}
            />
          ) : <p className="room-readonly" data-testid="read-only">{t('rooms.readOnly')}</p>}
        </div>
      </section>
      {page !== null && <PagePanel roomId={id} file={page} onClose={() => setPage(null)} />}
      {logOpen && page === null && turnId !== undefined && (
        <WorkLog entries={withBackground(turn.entries)} workflowId={turnId} live={running && turnId === turn.workflowId} renderTool={renderTool}
          onClose={() => setLogOpen(false)} />
      )}
      {dialog === 'people' && <PeopleDialog room={room} onChanged={() => void refresh()} onClose={() => setDialog(null)} />}
      {dialog === 'name' && <NameDialog room={room} onChanged={() => void refresh()} onClose={() => setDialog(null)} />}
      {dialog === 'notice' && <NoticeDialog roomId={id} agentsRead={room.agentsRead} onChanged={() => void refresh()} onClose={() => setDialog(null)} />}
    </div>
  );
}
