import { createContext, Fragment, memo, useCallback, useContext, useEffect, useId, useLayoutEffect, useMemo, useRef, useState, type MouseEvent, type ReactNode } from 'react';
import { t } from '../i18n';
import { Alert, type AlertTone } from '../components/Alert';
import { AttachmentChip, AttachmentChipList } from '../components/AttachmentChip';
import { Button } from '../components/Button';
import { cx } from '../components/cx';
import { Icon } from '../components/Icon';
import { Loading } from '../components/Loading';
import { useTopLoading } from '../components/topLoading';
import { Pill } from '../components/Pill';
import { StatusBadge, type StatusTone } from '../components/StatusBadge';
import { showAlert } from '../components/Toast';
import { Avatar } from '../shell/avatar';
import { navigate } from '../shell/router';
import { AnswerText } from './answer/AnswerText';
import { ConfirmationCard } from './ConfirmationCard';
import { ConnectCards, useConsentSplit, WithConnectCards } from './connect/ConnectCard';
import { useTypewriter } from './answer/typewriter';
import { AnswerReading } from './data/AnswerReading';
import { DataResponseCard } from './data/DataResponseCard';
import { bubblesOf } from './data/answer-bubbles';
import { answerTextOf, cardBook, piecesOf, type CardBook, type Piece } from './data/data-response';
import { answerTables, tableFoldId, type AnswerTable } from './data/answer-table';
import { revealBreakdown } from './data/DbInfoFold';
import { ResultItem } from './data/MessageResult';
import { lastSuccessItem } from './data/result-page';
import { usePersonalPrefs } from '../personal/prefs';
import { positionOf, turnsOf, type Turn } from './workspace/chat-result';
import { eventBus } from './workspace/event-bus';
import { DataBoxes } from './workspace/result-box';
import { useWorkspaceSession } from './workspace/session-hooks';
import { NARROW } from './workspace/narrow';
import { slideOf } from './workspace/slide';
import { DbSqlPane } from './workspace/db-sql-pane';
import { Workspace } from './workspace/workspace';
import { WorkspaceList } from './workspace/workspace-list';
import { WorkspacePanel } from './workspace/WorkspacePanel';
import { UndeclaredInquiriesButton } from './workspace/UndeclaredInquiries';
import { InquiryPurpose } from './workspace/inquiry-purpose';
import { InquiryPurposeChip } from './workspace/InquiryPurpose';
import { AnswerPicker } from './chat/AnswerPicker';
import { orchestratorName } from './chat/OrchestratorPicker';
import {
  ApiError, getSession,
  announceSessionsChanged, composerOffers, fileAddress, interruptWorkflow, markSessionRead, offersBefore, readFile, readTable,
  renameSession,
  chooseModel, chooseOrchestrator, chooseSandbox, getSandbox, listFiles, reactSessionMessage, removeUpload, retractFrom, sendMessage, sendWaitingNow, SESSION_READ, shareWorkflow, stopTool, takesImages,
  uploadFile, type ComposerOffers, type Orchestrator, type SandboxChoices,
} from './api';
import './chat/main.css';
import './session.css';
import { useCopy } from './chat/copy';
import { useBubbleMenu } from './chat/bubbleMenu';
import { ReactionBar, type BubbleReactions, type MessageReaction } from './chat/Reactions';
import { useAnswering } from '../screen/answering';
import { SessionMascot } from './SessionMascot';
import { Quoting, SaidWords, useQuoting, withQuote } from './chat/quote';
import { draftOf, putBack, takeHandoff, writeDraft, type Handoff } from './chat/drafts';
import { ChatDock, ChatPaneGrip } from './chat/chat-pane';
import { useChatKeybindings } from './chat/keybindings';
import { linkify } from './chat/linkify';
import { useScreenWords } from './chat/screenText';
import { isImage, type Held } from './chat/attachments';
import { AttachmentsModal } from './chat/ConversationAttachments';
import { DraftQuestionInput } from './chat/DraftQuestionInput';
import { memberName } from './chat/usePeopleOffer';
import { useOfferedModels, type ModelChoice } from './chat/ModelPicker';
import { stillAhead, type SaidAhead } from './chat/said-ahead';
import { pageStart, useRecentFirst, type Line } from './chat/recent';
import { backToPlace, leftFor, placeHere, placeKeyHere, pressedIn, type Pressed } from './chat/return-place';
import { ScrollDownButton } from './chat/ScrollDownButton';
import { answerNow } from './chat/answer-now';
import { useScrollFollow } from './chat/scroll';
import { useUnderComposer } from './chat/underComposer';
import { sameWords } from './chat/personTags';
import { steerQueue, useSteerQueue, waitingRow, wordsOf, type Queued } from './chat/steer-queue';
import { useWithdraw } from './chat/useWithdraw';
import { newsPlaces, quietNews } from './quietNews';
import {
  childrenOfTask, emptySession, foldedIntoTasks, isRetracted, isStopMark, isThinking, latestCutOff, leftOver, runningTool, withBackground, type Row,
} from './reducer';
import { QuestionEditor, RetractedTrace } from './QuestionEdit';
import { AnsweredQuestion } from './AnsweredQuestion';
import { laterAnswers } from './answered';
import { describeFailure } from './failure';
import { noticeText } from './format';
import { sameFields, sameList, useKeptMap } from './kept';
import { DayLine, dayStarts, SaidAt, SaidMark } from './Said';
import { PictureFile } from './PictureFile';
import { mayBePicture } from './picture';
import { SessionFile } from './SessionFile';
import { ToolCard, ToolScreen } from './ToolCard';
import { ToolScreenCard } from './ToolScreenCard';
import { AccountCard, accountItemOf } from '../account/AccountCard';
import { usePreferencesRefresh } from '../account/usePreferencesRefresh';
import { ToolTrace } from './ToolTrace';
import {
  answeredIn, AnsweredCard, looksWaiting, useWaitingCards, WaitingDock, waitsNow, withAnswered, type WaitingDockHandle,
} from './WaitingCards';
import { BriefBox, NO_WORKS, useHeldForCards, useSubSessions, WaitNews, WorkCard, WorkReports } from './Work';
import { VoiceTalk } from './VoiceTalk';
import { BackgroundPanel } from './BackgroundPanel';
import { WorkLog } from './WorkLog';
import { sessionPath } from './SessionList';
import { useHome, useSessionNews } from '../shell/home';
import { WorkPaneButton } from '../shell/WorkPaneView';
import { useFold } from '../shell/fold';
import { CHAT_MIN_PX, stepAside, PHONE } from '../shell/workPane';
import { afterCards, placeWorks } from './workPlace';
import { firstLine, itemsOf, previewOf, requesterOnly, timelineOf, type WorkflowGroup } from './workflows';
import type {
  AgentMessageEntry, Author, CanvasEntry, ConfirmationEntry, DataResponseEntry, FileEntry, FileItem, Member, NoticeEntry, PlanEntry,
  QuestionEntry, SubSession, TablePage, TaskEntry, ToolCallEntry, ToolStep, UserMessageEntry, VoiceTalkEntry,
} from './types';
import { answerRow, askedRow, usePassedAnswers } from './passedAnswers';
import { runsOf, isSilent, Thinking } from './turnRows';
import { plainTags } from './chat/personTags';
import { EmptyState } from '../components/EmptyState';
import { useSession, useNow } from './useSession';
import { useCanvas } from './canvas/CanvasPane';
import { useCanvasLooks, useConversationOnScreen } from './canvas/useCanvasLooks';
import { FollowUps, latestFollowUps } from './FollowUps';
import { PlanBox } from './PlanBox';
import { MyContextStatus } from '../custom-context/MyContextStatus';
import { universeName } from '../universe';
import { useHoldsUnsent } from '../desktop/unsent';

/**
 * The Universe the conversation stands in (PID-I30) — said when the person reaches more than one, so they know which data it
 * reads, and when they no longer reach it, since the next turn will be refused. `mine` is null until `/api/me` is read.
 */
function UniverseMark({ universeId, mine }: { universeId?: number; mine: number[] | null }) {
  if (universeId == null || mine === null) return null;
  if (!mine.includes(universeId)) {
    return <StatusBadge tone="warning" data-testid="session-universe" title={t('session.universe.goneTip')}>
      {t('session.universe.gone', { universe: universeName(universeId) })}</StatusBadge>;
  }
  if (mine.length < 2) return null;
  return <Pill tone="neutral" data-testid="session-universe" title={t('session.universe.tip')}>{universeName(universeId)}</Pill>;
}

/**
 * 이 대화를 돌리는 것(AGH-C16) — 고를 것이 둘 이상이면 작성란의 칩이 말하므로, 칩이 없고 자체 루프가 아닐 때만 말한다. `several` 은 고를
 * 것을 읽기 전에는 null 이고, 그동안은 그리지 않는다: 섰다 사라지면 머리줄이 튄다.
 */
function OrchestratorMark({ orchestrator, several }: { orchestrator?: Orchestrator; several: boolean | null }) {
  if (orchestrator === undefined || orchestrator === 'native' || several !== false) return null;
  return <Pill tone="neutral" data-testid="session-orchestrator" title={t('session.orchestrator.tip')}>
    {orchestratorName(orchestrator)}</Pill>;
}

const PHASE_TEXT = {
  running: 'session.phase.running',
  background: 'session.phase.background',
  asking: 'session.phase.asking',
} as const;
// 판정 칩 — 사람이 답해야 하는 때와 아직 끝나지 않은 때만 색이 붙고, 둘은 다른 색이다.
const PHASE_TONE: Record<keyof typeof PHASE_TEXT, StatusTone> = {
  running: 'running',
  background: 'neutral',
  asking: 'warning',
};

/**
 * 대화 화면 — web_quvi 채팅 칸(templates/chat/fragments/chat-panel.html)과 같은 markup·class 다. 사람이 여럿인 대화에서는 연
 * 턴이 옆 판(quring-web 에만 있는 것)에 선다.
 */
/** 올린 파일 하나 — 그림이면 칩이 썸네일로 선다. */
// 입력 칸의 첨부 칩 — 다음 말에 실을 것이다. 말에 실리면 칩은 입력 칸에서 내려 말 아래로 가고, 파일은 대화에 남는다.
type Pending = FileItem & { thumbUrl?: string };

// 돌아갈 말이 이만큼 기다려도 오지 않으면 최근 말에서 연다.
const PLACE_WAIT_MS = 5000;
// 그 말 위로 한 화면을 채우는 말풍선 수.
const PLACE_ABOVE = 20;

/** 새 대화가 넘긴 첫 질문의 key. */
const FIRST = 'pending-first';

/** 이어 받은 말의 줄을 이만큼까지 기다린다. arbitrary. */
const HANDING_MS = 5000;

export function SessionScreen({ id, universeIds = null, me }: {
  id: string; universeIds?: number[] | null;
  /** 보는 사람의 id — 사람이 여럿인 대화에서 내 말을 오른쪽에 세운다. */
  me?: string;
}) {
  const session = useSession(id);
  const { members, title, titleKnown, setTitle, retract, pin, reread, brief, openedByDefaultChat, subSessions } = session;
  const home = useHome();
  const isHome = home.kind === 'chat' && home.id === id;
  // 서브 세션은 또 다른 서브 세션을 열지 못한다 — 어느 쪽인지 읽은 뒤에 묻는다. 기본 채팅은 읽지 않아도 안다.
  const listedWorks = useSubSessions(isHome || openedByDefaultChat === false ? id : null, session.state.updates, subSessions);
  const works = listedWorks ?? NO_WORKS;
  const held = useHeldForCards(session.state.entries.length > 0,
    isHome ? listedWorks === null : home.kind === 'pending' && openedByDefaultChat === undefined);
  // 붙든 동안은 아직 아무것도 오지 않은 대화로 그린다.
  const state = held ? emptySession : session.state;
  const connection = held ? 'connecting' : session.connection;
  const caughtUp = !held && session.caughtUp;
  const titleReady = (title ?? state.title) !== undefined || titleKnown;
  // 기본 채팅 여부와 제목을 모두 알기 전에는 제목 영역과 뒤로가기 단추를 함께 기다린다 — '에이전트' 깜빡임과 제목 밀림을 막는다.
  const titled = !isHome && home.kind !== 'pending' && titleReady;
  const { workUnread } = useSessionNews();
  // 대화가 선 Universe 를 알기 전(pin 이 아직 null)에는 문구를 읽지 않는다 — 기본 Universe 의 문구가 먼저 비치지 않게.
  const words = useScreenWords(pin?.universeId, pin !== null);
  const offeredModels = useOfferedModels();
  const [repinning, setRepinning] = useState(false);
  // 이 대화가 고를 수 있는 샌드박스 프로필 — 읽지 못하면(배포에 샌드박스가 없거나 내 대화가 아니면) 묶음이 서지 않는다.
  const [sandbox, setSandbox] = useState<SandboxChoices | null>(null);
  useEffect(() => {
    let live = true;
    setSandbox(null);
    getSandbox(id).then((c) => live && setSandbox(c), () => undefined);
    return () => {
      live = false;
    };
  }, [id]);

  // 칩이 고른 모델·생각 수준 — 대화에 고정하고 다시 읽는다. 답이 도는 동안이거나 만든 사람이 아니면 서버가 거절한다.
  async function repin(choice: ModelChoice) {
    setRepinning(true);
    try {
      if ('sandbox' in choice) {
        // 샌드박스 프로필은 모델·생각 수준과 따로 간다 — 컨테이너는 다음 호출에서 바뀌고 파일은 그대로다.
        setSandbox(await chooseSandbox(id, choice.sandbox));
        return;
      }
      // 둘을 통째로 갈아 끼우므로 바꾸지 않는 쪽도 지금 값을 싣는다. 열린 대화의 「기본」은 모델이면 만든 사람의 기본, 생각 수준이면
      // 답하는 모델의 것이다.
      await chooseModel(id, 'model' in choice ? { model: choice.model, effort: pin?.effort ?? null }
        : { effort: choice.effort, model: pin?.model ?? null });
      reread();
    } catch (e) {
      showAlert(describeFailure(e), 'error');
    } finally {
      setRepinning(false);
    }
  }
  async function move(orchestrator: Orchestrator) {
    if (orchestrator === pin?.orchestrator) return;
    setRepinning(true);
    try {
      await chooseOrchestrator(id, orchestrator);
      reread();
    } catch (e) {
      showAlert(describeFailure(e), 'error');
    } finally {
      setRepinning(false);
    }
  }
  // 사람이 둘 이상인 대화 — 작성자가 보이고, 에이전트 턴은 한 줄로 접혀 옆 판에서 열린다. 사람이 하나면 다 펼친다.
  const many = members.filter((m) => m.kind === 'person').length >= 2;
  const tool = runningTool(state);
  const drawnEntries = useMemo(() => withBackground(state.entries), [state.entries]);
  const now = useNow(tool !== null || drawnEntries.some((r) => r.workflowId === state.workflowId && (r.entry as ToolCallEntry).background === 'run'));
  // What the new conversation handed over when it opened this one — read once, on arrival.
  const [handoff] = useState<Handoff | undefined>(() => takeHandoff(id));
  // 다음 턴이 이어 받는 말은 줄로 설 때까지 그 자리에 있다 — 끝내 오지 않으면 내린다.
  const [handedOut, setHandedOut] = useState<string[] | undefined>(undefined);
  useEffect(() => {
    if (state.handing === undefined) return undefined;
    const timer = setTimeout(() => setHandedOut(state.handing), HANDING_MS);
    return () => clearTimeout(timer);
  }, [state.handing]);
  const handing: Queued[] = state.handing === undefined || state.handing === handedOut ? []
    : leftOver(state.handing, state.workflowId === null ? [] : state.waiting).map((i) => ({ text: state.handing![i], files: state.handingFiles?.[i] }));
  const steered = useSteerQueue(id);
  const queued: Queued[] = [...handing,
    ...waitingRow(state.waiting, steered, state.workflowId, state.withdrawable, state.spoken, state.waitingFiles)];
  const stoodWaiting = useRef<string[]>([]);
  useLayoutEffect(() => { stoodWaiting.current = queued.map((q) => q.text); });
  const [error, setError] = useState('');
  const [note, setNote] = useState('');
  const [stopping, setStopping] = useState<string | null>(null);
  const [stoppingTurn, setStoppingTurn] = useState(false);
  const [openWorkflow, setOpenWorkflow] = useState<string | null>(null);
  // 오른쪽 판의 작업 기록이 보이는 턴.
  const [openLog, setOpenLog] = useState<string | null>(null);
  const [openBackground, setOpenBackground] = useState(false);
  // 백그라운드 작업이 없다고 읽은 때의 `state.updates` — 상태가 다시 오기 전까지 머리의 「백그라운드」를 거둔다.
  const [noneAt, setNoneAt] = useState<number | null>(null);
  const inBackground = !many && state.phase === 'background' && noneAt !== state.updates;
  const [offers, setOffers] = useState<ComposerOffers>(offersBefore);
  // 읽지 못한 것도 읽은 것이다 — 칩이 서지 않으므로 머리줄이 대신 말한다.
  const [offersSettled, setOffersSettled] = useState(false);
  const stood = offers.orchestrators?.available ?? [];
  // 입력 칸의 첨부 칩은 다음 말에 실을 것뿐이다 — 말을 보내면 칩은 입력 칸을 떠나 말 아래로 가고(일반 채팅처럼), 파일은 대화에 남아
  // 에이전트가 턴의 프롬프트에서 읽는다. 개수·합계 한도는 대화에 올라간 파일 전체에 걸리므로(CW-I21) 남은 파일(kept)도 센다.
  const [attached, setAttached] = useState<Pending[]>([]);
  const [kept, setKept] = useState<FileItem[]>([]);
  const [uploading, setUploading] = useState<Held[]>([]);
  // 첨부 목록 — null 이면 닫혀 있고, 글은 한도에 걸려 열린 사유다.
  const [attachmentsNotice, setAttachmentsNotice] = useState<string | null>(null);
  useHoldsUnsent(attached.length > 0 || uploading.length > 0, true);
  const thumbs = useRef<Pending[]>([]);
  thumbs.current = attached;
  const inputRef = useRef<HTMLTextAreaElement>(null);
  const { withdraw, busy: withdrawing } = useWithdraw(id, state, inputRef, giveBack);
  const lastBack = queued.map((q) => q.withdrawable === true && !q.spoken).lastIndexOf(true);
  const submitRef = useRef<HTMLButtonElement>(null);
  const bodyRef = useRef<HTMLDivElement>(null);
  const areaRef = useRef<HTMLDivElement>(null);
  const containerRef = useRef<HTMLDivElement>(null);
  const listRef = useRef<HTMLDivElement>(null);
  const topRef = useRef<HTMLDivElement>(null);
  const workflowActive = state.workflowId !== null;
  const thinking = isThinking(state);
  const answered = useMemo(() => {
    const answer = state.finishedWorkflow === undefined ? undefined : answerRow(state.entries, state.finishedWorkflow, false);
    return answer !== undefined && (answer.entry as AgentMessageEntry).text.trim() !== '';
  }, [state.entries, state.finishedWorkflow]);
  const shareable = shareableWorkflows(state.entries, state.workflowId);
  const folded = foldedIntoTasks(drawnEntries);
  // 값을 채운 문장은 줄로 서지 않고 그 턴의 답 안에 선다 — 답이 오기를 기다리는 것도 보이지 않는다.
  const book = cardBook(state.entries, state.workflowId);
  const waiting = useWaitingCards({ id, isHome, rows: state.entries, runningWorkflow: state.workflowId,
    caughtUp, connected: connection === 'open' });
  const dockRef = useRef<WaitingDockHandle>(null);
  const allRows = withAnswered(drawnEntries.filter((r) => !book.held.has(r.key)), waiting.answered);
  const unsaid = quietNews(allRows, state.workflowId, state.quietWorkflows, new Set(works.flatMap((work) => work.openedByWorkflowId ?? [])));
  const rows = unsaid.size === 0 ? allRows : allRows.filter((r) => !unsaid.has(r.workflowId));
  // 기본 채팅에서 막 시작한 턴은 여는 말이 와야 소식이 연 것인지 안다 — 그때까지 답을 기다리는 점도 세우지 않는다.
  const unsaidYet = state.workflowId !== null && (unsaid.has(state.workflowId) || isHome && !allRows.some((r) => r.workflowId === state.workflowId));
  // 사람이 여럿인 대화의 턴 줄은 물러난 말을 세지 않는다 — 접힌 줄은 한 사람의 대화에만 선다.
  const { lines, groups } = timelineOf(many ? rows.filter((r) => !isRetracted(r)) : rows, folded);
  const shown = openWorkflow === null ? undefined : groups.get(openWorkflow);
  const later = useMemo(() => laterAnswers(state.entries), [state.entries]);
  const answers = useKeptMap(answerTables(state.entries), sameFields);
  const ownCards = useKeptMap(book.own, sameList);
  const cardsById = useKeptMap(book.byId, Object.is);
  // 결과 패널(「SQL & 데이터」) — 답의 SQL 은 탭으로 가고, 답에는 그리로 가는 데이터 상자가 선다(CW-C17).
  useWorkspaceSession(id, state.entries, state.workflowId);
  usePreferencesRefresh(state.entries);
  const prefs = usePersonalPrefs();
  const turns = turnsOf(state.entries, state.workflowId);
  const ended = new Map<string, Turn>();
  for (const turn of turns.values()) if (turn.boxKey !== null && !turn.running) ended.set(turn.boxKey, turn);
  const boxTurns = useKeptMap(ended, sameTurn);
  // 빈 대화의 모양(머리말 아래 가운데 입력창)은 기록을 다 받은 뒤에만 — 여는 동안 그 모양이면 새 대화가 시작된 것처럼 보인다.
  // A conversation the new conversation just opened has nothing to load: it stays the empty conversation until its first
  // question comes back, which stands meanwhile as sent.
  // 보낸 말은 서버가 줄로 돌려주기를 기다리지 않고 곧바로 선다 — 새 대화가 넘긴 첫 질문도 같다.
  const [saidAhead, setSaidAhead] = useState<SaidAhead[]>(() => handoff?.firstMessage === undefined ? []
    : [{ key: FIRST, text: handoff.firstMessage, files: [], at: Date.now(), before: new Set(), early: false, answered: false }]);
  const ahead = stillAhead(saidAhead, state.entries, me);
  const entriesNow = useRef(state.entries);
  entriesNow.current = state.entries;
  // 보내기가 모두 답을 받고 모두 줄로 섰으면 비운다 — 하나씩 빼면 같은 글을 두 번 보냈을 때 먼저 온 줄을 뒤의 말이 제 것으로 본다.
  const allStand = saidAhead.length > 0 && ahead.length === 0 && saidAhead.every((s) => s.answered);
  useEffect(() => {
    if (allStand) setSaidAhead([]);
  }, [allStand]);
  const opening = handoff === undefined && connection === 'connecting' && state.entries.length === 0 && ahead.length === 0;
  const empty = !opening && state.entries.length === 0 && ahead.length === 0 && queued.length === 0
    && waiting.cards.length === 0;
  useUnderComposer(bodyRef, areaRef);
  const pastDrawn = useRef(false);
  useEffect(() => { pastDrawn.current = caughtUp; }, [caughtUp]);
  // 작업에 들어가며 누른 말 — 돌아온 대화는 맨 아래가 아니라 그 말에서 열린다. 그 말이 서면 null 이 되고, 자리는 scroll 이 지킨다.
  const [place, setPlace] = useState(placeHere);
  const scroll = useScrollFollow(areaRef, containerRef, state.entries.length > 0 || waiting.cards.length > 0, place,
    { answer: answerNow(state.entries), live: caughtUp && place === null });
  const pressed = useRef<Pressed | null>(null);
  useLayoutEffect(() => {
    const here = placeKeyHere();
    return () => leftFor(pressed.current, here);
  }, []);
  const screenRef = useRef<HTMLDivElement>(null);
  const paneRef = useRef<HTMLElement>(null);
  // 이 대화의 파일을 서버가 이 사람에게 내주었는가 — null 은 아직 답을 받지 못했고, undefined 는 물어보지 못했다.
  const [filesRead, setFilesRead] = useState<boolean | null | undefined>(null);
  // 사람이 여럿인 대화에서는 부탁한 사람의 화면에만 연다.
  const isMine = useCallback((workflowId: string) => !many || entriesNow.current.some((r) => r.workflowId === workflowId
    && r.entry.type === 'userMessage' && (r.entry as UserMessageEntry).author?.id === me), [many, me]);
  const canvas = useCanvas(id, state.entries, {
    caughtUp, person: me, readable: filesRead ?? (filesRead === undefined ? !many : null), isMine, covered: openLog !== null || openWorkflow !== null || openBackground, maxTabs: offers.canvasMaxTabs ?? 0,
    keepFile: keepFromCanvas, attachmentLimits: offers.attachmentLimits,
  });
  useCanvasLooks(id, state, canvas);
  useConversationOnScreen(id, state, canvas, waiting.cards, usePassedAnswers(state, caughtUp));
  // 보내는 중인 첨부는 말 아래에 서 있다 — 입력 칸에 또 세우지 않는다. 보내지 못하면 칩이 돌아온다.
  const going = new Set([...saidAhead.filter((s) => !s.answered).flatMap((s) => s.files.map((f) => f.name)),
    ...steered.filter((q) => q.workflowId === undefined).flatMap((q) => q.files ?? [])]);
  const inComposer = going.size === 0 ? attached : attached.filter((f) => !going.has(f.name));
  // 보낸 파일을 Canvas 에서 덮어쓰면 입력 칸에도 선다 — 한 파일이라 한도에는 한 번만 센다.
  const keptBelow = kept.filter((k) => !attached.some((f) => f.name === k.name));
  // 끈 사람에게는 이미 온 것도 보이지 않고, 설정을 읽기 전에는 끈 줄 모르니 기다린다.
  // 아직 화면에 아무것도 세우지 않은 소식 턴이 도는 동안에는 직전 추천 질의를 걷지 않는다 — 소식이 실제로 표시되는 순간 걷히고, NO_REPLY 로 끝나면 그대로 남는다.
  const followUps = prefs.read && prefs.followUps ? latestFollowUps(state.entries, workflowActive && !unsaidYet, unsaid) : null;
  // 보낸 말이 서는 순간 칩이 자리를 내준다 — 턴이 시작되기를 기다리지 않는다. 보내지 못하면 다시 선다.
  const saidNext = ahead.length > 0 || queued.length > 0;
  const cutOff = latestCutOff(state.entries, workflowActive);
  const days = dayStarts(rows.filter((r) => !isRetracted(r) && !folded.has(r.key)));
  // 한 사람의 대화에서 이어진 에이전트 말풍선의 시각은 묶음의 마지막에만 선다.
  const quiet = many ? NONE : timeless(rows.filter((r) => !isRetracted(r) && !folded.has(r.key)), days);

  // 긴 대화는 최근 것부터 그린다 — 위로 올리면 앞의 것이 이어 선다.
  const talk = many ? [] : rows.filter((row) => !folded.has(row.key));
  const spoken = many ? lines.filter((line) => line.kind !== 'row' || !isSilent(line.row)) : [];
  const placeAt = place === null ? -1 : talk.findIndex((row) => row.key === place.row && !isRetracted(row));
  const drawable = many ? spoken.map(lineOf) : talk.map(lineOfRow);
  const start = useRecentFirst(drawable, caughtUp, areaRef, listRef, topRef,
    state.earlier !== undefined, placeAt);
  // 누른 말과 그 위 한 화면쯤이 올 때까지 그리지 않는다 — 먼저 그리면 최근 말이 비치거나, 위가 비어 그 말이 제자리에 서지 못하고 튄다.
  const [waitedOut, setWaitedOut] = useState(false);
  const filled = placeAt >= 0 && (waitedOut || state.earlier === undefined || pageStart(drawable, placeAt + 1, PLACE_ABOVE) > 0);
  const seeking = place !== null && !filled;
  useTopLoading(opening || seeking);
  const placeGone = seeking && caughtUp && state.earlier === undefined;
  const openAtLatest = useCallback(() => {
    setPlace(null);
    scroll.toBottomNow(false);
  }, [scroll.toBottomNow]);
  useEffect(() => {
    if (filled && caughtUp) setPlace(null);
  }, [filled, caughtUp]);
  useEffect(() => {
    if (!seeking) return undefined;
    const timer = setTimeout(() => setWaitedOut(true), placeGone ? 0 : PLACE_WAIT_MS);
    return () => clearTimeout(timer);
  }, [seeking, placeGone]);
  useEffect(() => {
    if (waitedOut && seeking) openAtLatest();
  }, [waitedOut, seeking, openAtLatest]);

  // 오른쪽 판은 하나다 — 작업 기록·연 턴·백그라운드 작업·결과 패널 가운데 나중에 연 것만 선다.
  const workspaceOpen = Workspace.isOpen();
  useEffect(() => {
    if (!workspaceOpen) return;
    setOpenLog(null);
    setOpenWorkflow(null);
    setOpenBackground(false);
  }, [workspaceOpen]);
  function toggleLog(workflowId: string) {
    if (Workspace.isOpen()) Workspace.close();
    setOpenWorkflow(null);
    setOpenBackground(false);
    setOpenLog((was) => (was === workflowId ? null : workflowId));
  }
  function showWorkflow(workflowId: string) {
    if (Workspace.isOpen()) Workspace.close();
    setOpenLog(null);
    setOpenBackground(false);
    setOpenWorkflow(workflowId);
  }
  function toggleBackground() {
    if (Workspace.isOpen()) Workspace.close();
    setOpenLog(null);
    setOpenWorkflow(null);
    setOpenBackground((was) => !was);
  }
  // 작업창까지 셋이 서서 대화가 너무 좁아지면 작업창이 비켜 선다. 판이 열릴 때와 창 크기가 바뀔 때만 잰다 — 사람이 그 뒤에 다시 연
  // 작업창은 그대로 둔다.
  const otherSide = openLog !== null || shown !== undefined || openBackground;
  const sideShown = workspaceOpen || otherSide;
  const madeRoom = useRef(false);
  useLayoutEffect(() => {
    if (!sideShown) return;
    const measure = () => {
      // 움직이는 중의 폭은 선 폭이 아니다 — 닫히다 되돌아오면 앞서 정한 대로 한다.
      if (screenRef.current?.querySelector(':scope > .workspace[data-folding]')) {
        stepAside(madeRoom.current);
        return;
      }
      const width = paneRef.current?.getBoundingClientRect().width ?? 0;
      madeRoom.current = width > 0 && width < CHAT_MIN_PX && !window.matchMedia(PHONE).matches;
      if (madeRoom.current) stepAside(true);
    };
    measure();
    window.addEventListener('resize', measure);
    return () => {
      window.removeEventListener('resize', measure);
      stepAside(false);
    };
  }, [sideShown]);
  // 결과 패널은 밀려 들어오고 나간다. 다른 판과 자리를 바꾸거나, 떠난 대화에서 열린 채 온 패널을 걷을 때는 움직이지 않는다.
  // 위의 재기가 먼저다 — 움직이기 시작하면 대화는 아직 넓다.
  const cameOpen = useRef(workspaceOpen);
  const fold = useFold<HTMLDivElement>(workspaceOpen, (panel) => slideOf(panel, prefs.chatSide), otherSide || cameOpen.current);
  useLayoutEffect(() => { if (!workspaceOpen) cameOpen.current = false; }, [workspaceOpen]);
  // 전체 화면에서 닫으면 그 폭 그대로 나간다.
  const wasFull = useRef(false);
  if (workspaceOpen) wasFull.current = Workspace.full;
  // 폰에서 결과 패널이 열려 있으면 대화는 아래 띠로 남는다 — 띠는 보이고 눌리므로 끊는(inert) 것은 보이지 않는 대화뿐이다. 접힌 띠에서는
  // 대화의 몸이 그것이다: 끊지 않으면 보이지 않는 입력칸이 포커스를 쥐고 키보드가 패널을 덮는다. 패널이 움직이는 동안은 띠가 아니라
  // 대화 전체가 그 아래에 있다.
  const docked = NARROW.matches && fold.shown && !fold.moving;
  const dockFolded = docked && !Workspace.dockAsking;

  async function run(action: () => Promise<unknown>): Promise<boolean> {
    setError('');
    try {
      await action();
      return true;
    } catch (e) {
      setError(describeFailure(e));
      return false;
    }
  }

  // 그림 첨부의 하한선은 대화가 선 Universe 의 것이다 — 그 Universe 를 안 뒤에 읽는다.
  const offersUniverse = pin?.universeId;
  const pinKnown = pin !== null;
  useEffect(() => {
    if (!pinKnown) return undefined;
    let live = true;
    composerOffers(offersUniverse ?? undefined).then((offered) => { if (live) setOffers(offered); }, () => undefined)
      .then(() => { if (live) setOffersSettled(true); });
    return () => { live = false; };
  }, [pinKnown, offersUniverse]);
  async function recheckImages() {
    const offered = await composerOffers(offersUniverse ?? undefined);
    // A failed read offers nothing — it must not take the attach button away.
    if (offered.attachments) setOffers(offered);
    return offered.imageAttachments;
  }

  // The files picked before the conversation existed — they go to its workspace now. `handoff` holds them for one mount.
  // 새 대화가 넘긴 첫 질문 — 정책을 읽은 뒤 문을 지나야 간다. 붙잡히면 입력칸에 남고, 고르면 입력칸의 글로 보내기가 이어진다(web_quvi
  // 입력칸의 문과 같다). 앞쪽 문이라 그 한 번은 send 가 쓴다.
  const handedFirst = useRef(handoff?.firstMessage);
  useEffect(() => {
    const first = handedFirst.current;
    handedFirst.current = undefined;
    if (first === undefined) return;
    void InquiryPurpose.reading.then(async () => {
      if (InquiryPurpose.holdsQuestion(() => void sendRef.current(draftOf(id).trim() || first))) {
        setSaidAhead((s) => s.filter((x) => x.key !== FIRST));
        putBack(id, first);
        return;
      }
      await sendRef.current(first, { first: true });
    });
  }, []);
  const handedFiles = useRef(handoff?.files ?? []);
  useEffect(() => {
    const files = handedFiles.current;
    handedFiles.current = [];
    if (files.length > 0) {
      setOffers((o) => ({ ...o, attachments: true }));
      void attach(files);
    }
  }, []);

  // A waiting message the answer took in comes back as a message of its own — it stops waiting before that is painted, or it would
  // stand twice for a frame.
  const seenJoined = useRef(new Set<string>());
  useLayoutEffect(() => {
    for (const row of state.entries) {
      const m = row.entry as UserMessageEntry;
      if (m.type !== 'userMessage' || !m.joined || m.id === undefined || seenJoined.current.has(m.id)) continue;
      seenJoined.current.add(m.id);
      steerQueue.taken(id, m.text, row.workflowId);
    }
  }, [state.entries, id]);

  // Another turn runs — what the one before never took in is the agent's to start a turn with or keep (steer-queue.ts).
  useEffect(() => {
    if (state.workflowId !== null) steerQueue.settle(id, state.workflowId);
  }, [state.workflowId, id]);

  // 멈추기를 보낸 뒤 턴이 끝날 때까지 버튼은 「중단 중」이다 — 먹었는지 모르면 다시 누르게 된다. 기다리던 말이 곧바로 여는 다음 턴은 다시
  // 멈출 수 있어야 한다.
  useEffect(() => setStoppingTurn(false), [state.workflowId]);

  // 새 항목·이어 붙는 답 — 바닥에 있을 때만 따라 내려간다.
  // 그리지 않는 항목(답보다 몇 초 늦게 오는 이어서 물을 문장)은 새 항목이 아니다 — 바닥 가까이에서 읽던 글을 끌어 내리면 안 된다.
  const drawnRows = useRef<Row[]>([]);
  const nowDrawn = state.entries.filter((r) => !isSilent(r));
  if (nowDrawn.length !== drawnRows.current.length || nowDrawn.some((r, i) => r !== drawnRows.current[i])) drawnRows.current = nowDrawn;
  // 연 뒤에 이어 받는 앞쪽 기록도 여기를 지난다 — 끝이 그대로면 새로 온 것이 아니다.
  const stoodLast = useRef<unknown[]>([]);
  useLayoutEffect(() => {
    const last = [drawnRows.current.at(-1), thinking, ahead.length, queued.length];
    const arrived = last.some((v, i) => v !== stoodLast.current[i]);
    stoodLast.current = last;
    scroll.follow(arrived);
  }, [drawnRows.current, thinking, ahead.length, queued.length, start, seeking, scroll.follow]);

  // 편 띠는 가장 최근 답을 보인다 — 펴는 순간 대화가 위에서 멈춰 있으면 오래된 말이 보인다.
  useLayoutEffect(() => {
    if (docked && !dockFolded) scroll.toBottomNow(false);
  }, [docked, dockFolded, scroll.toBottomNow]);

  // 그 사람이 끌어 둔 대화 폭(설정). 끄는 동안은 손잡이가 같은 자리에 직접 심는다.
  useLayoutEffect(() => {
    if (prefs.chatPaneWidth) screenRef.current?.style.setProperty('--chat-pane-width', prefs.chatPaneWidth);
  }, [prefs.chatPaneWidth]);

  async function stopTurn(): Promise<boolean> {
    if (stoppingTurn) return true;
    setStoppingTurn(true);
    setError('');
    try {
      await interruptWorkflow(id);
      return true;
    } catch (e) {
      console.error('Stop failed:', e);
      setStoppingTurn(false);
      setError(t('session.stop.failed'));
      return false;
    }
  }
  useAnswering(state.workflowId === null || stoppingTurn ? null : { turn: state.workflowId, stop: stopTurn });

  const [sendingNow, setSendingNow] = useState(false);
  async function sendWaiting() {
    if (sendingNow || stoppingTurn) return;
    setSendingNow(true);
    try {
      await sendWaitingNow(id);
    } catch (e) {
      showAlert(t('chat.input.sendNowFailed', { reason: describeFailure(e) }), 'error');
    } finally {
      setSendingNow(false);
    }
  }

  async function sendNow(typed: string) {
    if (typed === '' && inComposer.length === 0 ? queued.length > 0 : await send(typed) && !saysStop(typed)) await sendWaiting();
  }

  useChatKeybindings({ input: inputRef, submit: submitRef, canStop: workflowActive && !stoppingTurn, onStop: stopTurn });

  /**
   * 질문 수정 = 걷어내기 + 새로 묻기(web_quvi app.js handleQuestionEdit). 순서가 계약이다: 걷어내기가 먼저다 — 먼저 물으면 그 질문이
   * 아직 살아 있는 옛 맥락 위에서 돈다. 화면도 서버가 걷어낸 뒤에만 같은 자리를 접는다 — 먼저 지우면 실패했을 때 화면에만 없는 대화가
   * 생긴다. 물린 자리에 도는 답이 있으면 서버가 멈춘 뒤에 답한다.
   */
  async function editQuestion(entryId: string, edited: string) {
    // 고친 질문도 새 조회다 — 목적을 고르기 전이면 걷어내기 전에 멈춘다.
    if (InquiryPurpose.holdsQuestion(() => void editQuestion(entryId, edited), { final: true })) return;
    setError('');
    setNote('');
    try {
      await retractFrom(id, entryId);
    } catch (e) {
      console.error('Question edit failed:', e);
      showAlert(t('session.edit.failed'), 'error');
      return;
    }
    retract(entryId);
    scroll.toSent();
    // 물린 뒤에 보내지 못하면 고친 문장이 갈 곳이 없다 — 입력칸으로 간다.
    await deliver(edited, [], { fresh: true, edits: entryId });
  }
  const [reactionOverrides, setReactionOverrides] = useState<Record<string, MessageReaction[]>>({});
  useEffect(() => { setReactionOverrides({}); }, [id]);
  const sessionReactions = useMemo<SessionReactionsValue>(() => ({
    of: (entryId, initial) => reactionOverrides[entryId] ?? initial,
    react: (entryId, emoji, add) => {
      if (!id) return;
      void reactSessionMessage(id, entryId, emoji, add).then((res) => {
        setReactionOverrides((prev) => ({ ...prev, [entryId]: res.reactions }));
        for (const subId of res.readSessions ?? []) {
          window.dispatchEvent(new CustomEvent(SESSION_READ, { detail: { sessionId: subId, readAt: Date.now() } }));
        }
      }).catch(() => undefined);
    },
  }), [id, reactionOverrides]);

  const keptFiles = useMemo(() => ({ sessionId: id, known: filesRead !== null, kept: new Map(kept.map((f) => [f.name, f.size])),
    list: () => setAttachmentsNotice(''),
    open: (name: string, size?: number) => actions.openFile(name, size) }), [kept, id, filesRead]);
  const quote = useCallback((words: string) => {
    const next = withQuote(draftOf(id), words);
    writeDraft(id, next);
    requestAnimationFrame(() => {
      inputRef.current?.focus();
      inputRef.current?.setSelectionRange(inputRef.current.value.length, inputRef.current.value.length);
    });
  }, [id]);
  const aheadSeq = useRef(0);
  const sendRef = useRef(send);
  sendRef.current = send;

  // 올리는 중에 뺀 카드 — 아직 보내기 전이면 올리지 않고, 이미 올라간 것은 대화에서 지운다.
  const cancelled = useRef(new WeakSet<Held>());

  // 붙기는 했지만 사람이 생각한 대로 읽히지 않는 것을 알린다 — 알리지 않으면 에이전트가 다 본 줄 안다.
  async function tellHowRead(placed: FileItem[]) {
    placed.filter((f) => f.partlyUnpacked).forEach((f) => showAlert(t('session.attach.partlyUnpacked', { name: f.name }), 'warning'));
    const images = placed.filter(isImage);
    if (images.length === 0) return;
    // 열 때 읽은 답은 모델을 아직 몰라서 아니라고 했을 수 있다.
    const seen = takesImages(offers, pin?.orchestrator)
      || await composerOffers(offersUniverse ?? undefined).then((now) => takesImages(now, pin?.orchestrator), () => true);
    const names = (files: FileItem[]) => files.map((f) => f.name).join(', ');
    const reduced = images.filter((f) => f.shownReduced);
    if (!seen) showAlert(t('session.attach.imagesUnseen', { name: names(images) }), 'info');
    else if (reduced.length > 0) showAlert(t('session.attach.shownReduced', { name: names(reduced) }), 'info');
  }

  async function attach(files: File[]) {
    const holds: Held[] = files.map((f) => ({ name: f.name, size: f.size }));
    setUploading((u) => [...u, ...holds]);
    const arrived: FileItem[] = [];
    for (const [i, file] of files.entries()) {
      if (cancelled.current.has(holds[i])) continue;
      try {
        const placed = await uploadFile(id, file);
        const thumbUrl = isImage(file) ? URL.createObjectURL(file) : undefined;
        const kept = placed.slice(0, 1).map((f) => ({ ...f, thumbUrl }));
        if (!cancelled.current.has(holds[i])) arrived.push(...kept);
        setAttached((a) => [...a, ...kept]);
        // 지우지 못하면 detach 가 알리고 카드가 남는다 — 대화에 있는 파일이 보이지 않으면 안 된다.
        if (cancelled.current.has(holds[i])) await Promise.all(kept.map((f) => detach(f.name)));
      } catch (e) {
        showAlert(t('session.attach.uploadFailed', { reason: describeFailure(e) }), 'error');
      }
      setUploading((u) => u.filter((x) => x !== holds[i]));
    }
    await tellHowRead(arrived);
  }

  // Canvas 의 페이지가 만든 파일 — 올린 첨부와 똑같이 다음 말과 함께 간다. 덮어쓴 파일이 이미 입력 칸에 있으면 그 칩을 바꾼다.
  async function keepFromCanvas(file: File, overwrite: boolean): Promise<string> {
    const [placed] = await uploadFile(id, file, overwrite);
    void tellHowRead([placed]);
    const thumbUrl = isImage(file) ? URL.createObjectURL(file) : undefined;
    setAttached((a) => {
      a.filter((f) => f.name === placed.name && f.thumbUrl).forEach((f) => URL.revokeObjectURL(f.thumbUrl as string));
      return [...a.filter((f) => f.name !== placed.name), { ...placed, thumbUrl }];
    });
    return placed.name;
  }

  function cancelUpload(held: Held) {
    cancelled.current.add(held);
    setUploading((u) => u.filter((x) => x !== held));
  }

  // 다시 연 대화는 올린 파일이 작업 공간에 남아 개수·합계에 든다 — 그 파일들을 칩으로 되살려 칩이 곧 이 대화의 첨부가 되게 한다.
  useEffect(() => {
    let live = true;
    listFiles(id).then((items) => {
      if (!live) return;
      setFilesRead(true);
      setKept(items.filter((f) => f.attached));
    }, (e: unknown) => { if (live) setFilesRead(e instanceof ApiError && e.status === 403 ? false : undefined); });
    return () => { live = false; };
  }, [id]);

  useEffect(() => () => thumbs.current.forEach((f) => f.thumbUrl && URL.revokeObjectURL(f.thumbUrl)), []);

  // 입력 칸의 칩을 내리거나 첨부 목록에서 빼면 파일이 이 대화에서 빠진다 — 지우지 못하면 칩이 남아야 개수와 맞는다.
  async function detach(name: string) {
    try {
      await removeUpload(id, name);
    } catch (e) {
      showAlert(t('session.attach.removeFailed', { reason: describeFailure(e) }), 'error');
      return;
    }
    setKept((k) => k.filter((f) => f.name !== name));
    setAttached((a) => {
      a.filter((f) => f.name === name && f.thumbUrl).forEach((f) => URL.revokeObjectURL(f.thumbUrl as string));
      return a.filter((f) => f.name !== name);
    });
  }

  // 거둔 말의 첨부는 대화에 남은 파일이다 — 입력 칸에 다시 세워 다음 말과 함께 가거나 내릴 수 있게 한다.
  function giveBack(names: string[]) {
    const files = kept.filter((f) => names.includes(f.name));
    setAttached((a) => [...a, ...files.filter((f) => !a.some((x) => x.name === f.name))]);
  }

  const saysStop = (typed: string) => workflowActive && !many
    && typed.replace(/[.!]+$/, '').toLowerCase() === t('chat.input.stopWord');

  // 이어서 물을 문장도 이 길로 간다 — 직접 친 질문과 같은 경로라야 첨부의 전송 규칙이 한 자리에 산다(web_quvi FollowUps._send).
  async function send(typed: string, { first = false } = {}): Promise<boolean> {
    const body = typed;
    const files = inComposer;
    // 글도 첨부도 없으면 보내지 않는다. 첨부가 있으면 빈 텍스트로도 턴을 열 수 있다(#11640).
    if (body === '' && files.length === 0) return false;
    // 도는 답에 「멈춰줘」라고만 쓰면 보태는 말이 아니라 멈춤 단추다 — 사람이 여럿인 대화에서는 남에게 한 말일 수 있어 그대로 보낸다.
    if (saysStop(body)) {
      writeDraft(id, '');
      stopTurn();
      return true;
    }
    // 조회 목적을 고르기 전이면 창을 열고 친 글은 그대로 둔다 — 조회마다 고르는 Universe 는 창에서 고르면 이 보내기가 이어진다. 도는
    // 답에 보태는 말은 새 조회가 아니다.
    if (!workflowActive && InquiryPurpose.holdsQuestion(() => void sendRef.current(typed), { final: true })) {
      if (first) {
        setSaidAhead((s) => s.filter((x) => x.key !== FIRST));
        putBack(id, typed);
      }
      return false;
    }
    // 새 대화가 넘긴 첫 질문은 입력칸에서 온 것이 아니다 — 여는 동안 친 글을 지우지 않는다.
    if (!first) writeDraft(id, '');
    setNote('');
    // 지난 말이 아직 서지 않았으면 미끄러질 자리가 없다 — 그 말들이 서는 만큼 훑고 지나가게 된다.
    if (seeking || !caughtUp) openAtLatest();
    else {
      setPlace(null);
      scroll.toSent();
    }
    return deliver(body, files, first ? { standing: FIRST } : {});
  }

  /**
   * 말 하나를 보내고, 서버가 줄로 돌려줄 때까지 화면에 세워 둔다. 보내지 못하면 글은 입력칸으로 돌아간다.
   *
   * @param standing 이미 서 있는 말의 key — 새 대화가 넘긴 첫 질문은 이 화면이 열릴 때부터 서 있다
   * @param fresh 도는 답을 서버가 방금 멈췄다 — 화면이 아직 모르더라도 보태는 말이 아니라 새 질문이다
   * @param restore 보내지 못한 글을 입력칸에 되돌리는가 — 글이 다른 칸에 그대로 남아 있으면 false
   */
  async function deliver(body: string, files: Pending[],
    { standing, fresh = false, edits }: { standing?: string; fresh?: boolean; edits?: string } = {}): Promise<boolean> {
    // Sent while an answer runs, it waits until the answer takes it in — put there before the send
    // answers, since the answer may take it in first.
    const names = files.map((f) => f.name);
    const words = wordsOf(body, names);
    const waiting = workflowActive && !fresh ? steerQueue.add(id, words, names) : null;
    const key = standing ?? `ahead-${++aheadSeq.current}`;
    const mine: SaidAhead = { key, text: body, files: files.map((f) => ({ name: f.name, size: f.size })), at: Date.now(),
      before: new Set(entriesNow.current.map((r) => r.key)), early: handoff === undefined && (entriesNow.current.length === 0 || state.earlier !== undefined), answered: false };
    if (waiting && standing !== undefined) setSaidAhead((s) => s.filter((x) => x.key !== standing));
    else if (!waiting && standing === undefined) setSaidAhead((s) => [...s, mine]);
    // 그사이 줄로 섰는가 — 응답을 잃은 보내기도 서버에는 닿았을 수 있다.
    const stands = (answer: Partial<SaidAhead>) => stillAhead([{ ...mine, ...answer }], entriesNow.current, me).length === 0;
    const sent = await run(async () => {
      const res = await sendMessage(id, body, names, { edits });
      // 보낸 칩은 입력 칸에서 내려 말 아래로 간다 — 파일은 대화에 남아 한도에 든다.
      if (files.length > 0) {
        files.forEach((f) => f.thumbUrl && URL.revokeObjectURL(f.thumbUrl));
        setAttached((a) => a.filter((f) => !files.some((x) => x.name === f.name)));
        setKept((k) => [...k.filter((f) => !files.some((x) => x.name === f.name)), ...files.map(({ thumbUrl, ...file }) => file)]);
      }
      // 말한 사람은 그 대화를 보고 있었다 — 서버도 올리지만, 레일의 점은 이 답으로 곧바로 걷힌다. 읽음을 남기지 못해도 보낸 말은 섰다.
      markSessionRead(id).catch(() => undefined);
      if (waiting && res.mode === 'joined') steerQueue.sentInto(id, waiting, res.workflowId);
      else if (waiting) steerQueue.drop(id, waiting);
      const answer = { answered: true, workflowId: res.workflowId };
      if (!waiting && res.mode === 'joined' && !stands(answer)) {
        // 보내는 사이 다른 턴이 서 그 답에 보태졌다 — 답이 받을 때까지 기다리는 줄로 옮긴다.
        setSaidAhead((s) => s.filter((x) => x.key !== key));
        steerQueue.sentInto(id, steerQueue.add(id, words, names), res.workflowId);
      } else {
        setSaidAhead((s) => s.map((x) => (x.key === key ? { ...x, ...answer } : x)));
      }
      if (res.mode === 'posted') setNote(t('session.message.postedNote'));
    });
    if (!sent) {
      if (waiting) steerQueue.drop(id, waiting);
      const reached = !waiting && stands({});
      setSaidAhead((s) => (reached ? s.map((x) => (x.key === key ? { ...x, answered: true } : x)) : s.filter((x) => x.key !== key)));
      // It never reached the conversation — back into the input, ahead of anything written since (web_quvi QuestionInput.prepend).
      if (!reached) putBack(id, body);
    }
    return sent;
  }

  /** 그 답의 탭을 열고 「조회 정보」를 「조회 기준」 탭으로 펼친다 — 데이터 상자를 누른 것과 같은 길이다(web_quvi openCriteria). */
  function openCriteria(target: { workflowId: string; index: number | null }) {
    eventBus.emit('chat:open-result-tab', target);
    // 「조회 정보」는 탭이 선 뒤에 그려진다 — 그린 다음에 펼친다.
    requestAnimationFrame(() => revealBreakdown('workspace'));
  }

  /** 「이렇게 이해했어요」의 다시 묻기 — 직접 친 질문과 같은 길(입력칸을 거친 전송)이라 첨부의 규칙이 한 자리에 산다. */
  function askAgain(question: string) {
    if (workflowActive) return;
    if (uploading.length > 0) {
      showAlert(t('chat_conversation.questionInput.uploadInProgress'), 'warning');
      return;
    }
    void send(question.trim());
  }

  function fillComposer(question: string) {
    writeDraft(id, question);
    requestAnimationFrame(() => {
      inputRef.current?.focus();
      inputRef.current?.setSelectionRange(question.length, question.length);
    });
  }

  // 줄은 memo 라 넘긴 함수가 바뀌면 다시 그려진다 — 줄에는 늘 같은 함수들을 주고, 부르는 때의 화면이 답한다.
  const act: RowActions = {
    stop: (row) => {
      const entryId = row.entry.id as string;
      setStopping(entryId);
      run(() => stopTool(id, entryId)).finally(() => setStopping((s) => (s === entryId ? null : s)));
    },
    readItem: (row, toolId, n, offset) => readTable(id, row.workflowId, toolId, n, offset),
    openResult: (target) => openCriteria(target),
    ask: askAgain,
    fill: fillComposer,
    edit: (row, edited) => void editQuestion(row.entry.id as string, edited),
    openLog: toggleLog,
    reveal: (name) => canvas.reveal(name),
    openFile: (name, size) => canvas.openFile(name, size),
  };
  const actNow = useRef(act);
  actNow.current = act;
  const [actions] = useState<RowActions>(() => ({
    stop: (...a) => actNow.current.stop(...a),
    readItem: (...a) => actNow.current.readItem(...a),
    openResult: (...a) => actNow.current.openResult(...a),
    ask: (...a) => actNow.current.ask(...a),
    fill: (...a) => actNow.current.fill(...a),
    edit: (...a) => actNow.current.edit(...a),
    openLog: (...a) => actNow.current.openLog(...a),
    reveal: (...a) => actNow.current.reveal(...a),
    openFile: (...a) => actNow.current.openFile(...a),
  }));

  const openPage = canvas.shown?.owner === id && canvas.shown.answer === undefined ? canvas.shown.name : null;
  const fileCard = useCallback((name: string, size?: number, testId?: string, page = false) => (
    <SessionFile sessionId={id} name={name} size={size} testId={testId} open={openPage === name}
      onOpen={() => (page ? actions.reveal(name) : actions.openFile(name, size))} />
  ), [id, openPage, actions]);

  // Claude Code·Codex 는 도구 호출 하나를 끊지 못한다 — 답 전체의 중지만 있다.
  const stopsOneTool = pin?.orchestrator === undefined || pin.orchestrator === 'native';
  const renderRow = (row: Row, inTab = false) => {
    const live = row.workflowId === state.workflowId;
    return (
      <EntryView
        row={row}
        showAuthor={many}
        members={members}
        live={live}
        signal={state.signals[row.entry.id ?? '']}
        steps={state.steps[row.entry.id ?? '']}
        me={me}
        own={ownCards.get(row.key)}
        cards={cardsById}
        now={live && row.entry.type === 'toolCall' ? now : 0}
        stopping={stopping === row.entry.id}
        canStop={stopsOneTool}
        answer={inTab ? undefined : answers.get(row.key)}
        turn={boxTurns.get(row.key)}
        quiet={!inTab && quiet.has(row.key)}
        inCard={!inTab && prefs.resultPlace === 'chat'}
        sessionId={id}
        actions={actions}
        fileCard={fileCard}
        canvasSize={row.entry.type === 'canvas' ? sizeOf(row.workflowId, (row.entry as CanvasEntry).name) : undefined}
        shown={later.words.get(row.key)}
        answeredBelow={later.questions.has(row.key)}
        requester={many && row.entry.type === 'question' ? (groups.get(row.workflowId)?.opener?.entry as UserMessageEntry | undefined)?.author : undefined}
        editable={!many && row.entry.id !== undefined && (row.entry as UserMessageEntry).origin === undefined}
      />
    );
  };

  /** 답 탭 하나 — 대화의 답을 다시 그릴 뿐이라 이어 쓰는 글도 함께 자라고, 걷어낸 답은 여기서도 없다. */
  const answerOf = (workflowId: string): ReactNode => {
    const running = workflowId === state.workflowId;
    const answer = answerRow(state.entries, workflowId, running);
    const asked = askedRow(state.entries, workflowId);
    return (
      <>
        {asked !== undefined && (
          <blockquote className="canvas-answer__asked">
            <Icon name="replyArrow" /><span>{plainTags((asked.entry as UserMessageEntry).text)}</span>
          </blockquote>
        )}
        {answer !== undefined ? <div data-row={answer.key}>{renderRow(answer, true)}</div> : running ? <Thinking />
          : !caughtUp || state.earlier !== undefined ? <Loading center /> : <EmptyState>{t('canvas.answer.gone')}</EmptyState>}
      </>
    );
  };

  /** 항목 하나 — 서브에이전트는 접힌 한 줄 안에 자기 항목을 품는다. */
  const renderBlock = (row: Row): ReactNode => row.entry.type === 'task' ? (
    <TaskCard task={row.entry as TaskEntry} count={childrenOfTask(drawnEntries, row.entry as TaskEntry).length}>
      {childrenOfTask(drawnEntries, row.entry as TaskEntry).map((child) => (
        <li key={child.key}>{renderRow(child)}</li>
      ))}
    </TaskCard>
  ) : renderRow(row);

  // 답이 채운 페이지는 그 페이지의 카드로 선다 — 같은 파일의 카드가 또 서지 않게 한다. 서브 세션의 결과 파일은 옮겨 온 것이라 말의 소식이 싣는다.
  const pages = new Set(rows.filter((r) => r.entry.type === 'canvas' && !(r.entry as CanvasEntry).answer).map((r) => `${r.workflowId} ${(r.entry as CanvasEntry).name}`));
  // 기본 채팅은 끝없이 이어지는 대화라 앞부분을 접었다는 말이 되풀이된다 — 거기서는 세우지 않는다.
  // 사람을 기다리는 카드는 입력창 위에만 선다 — 끝나면 이 자리에 선다.
  const isDrawn = (row: Row) => !isSilent(row)
    && !waitsNow(row, state.workflowId)
    && !(row.entry.type === 'compaction' && isHome)
    && !(row.entry.type === 'userMessage' && (row.entry as UserMessageEntry).origin === 'brief' && brief !== null)
    && !(row.entry.type === 'file' && pages.has(`${row.workflowId} ${(row.entry as FileEntry).name}`));
  const sizeOf = (workflowId: string, name: string) => (rows.find((r) => r.workflowId === workflowId && r.entry.type === 'file'
    && (r.entry as FileEntry).name === name)?.entry as FileEntry | undefined)?.size;

  /** 그 턴의 마지막 줄 아래에 서는 것 — 서브 세션이 만든 파일. 도는 동안에는 세우지 않는다: 답이 같은 파일을 낼 수 있다. */
  const filesOf = new Map<string, string[]>();
  const reportedOf = new Map<string, string[]>();
  for (const { workflowId, entry } of rows) {
    if (entry.type === 'file') filesOf.set(workflowId, [...(filesOf.get(workflowId) ?? []), (entry as FileEntry).name]);
    else if (entry.type === 'userMessage' && (entry as UserMessageEntry).reports) {
      reportedOf.set(workflowId, [...(reportedOf.get(workflowId) ?? []), ...(entry as UserMessageEntry).reports!.flatMap((report) => report.files ?? [])]);
    }
  }
  const reportedFiles = (workflowId: string): ReactNode => {
    const reported = workflowId === state.workflowId ? [] : (reportedOf.get(workflowId) ?? [])
      .filter((name) => !filesOf.get(workflowId)?.includes(name) && !pages.has(`${workflowId} ${name}`));
    if (reported.length === 0) return null;
    return (
      <div className="work-cards" data-testid={`turn-end-${workflowId}`}>
        {reported.map((name) => <div key={name}>{fileCard(name)}</div>)}
      </div>
    );
  };
  // 첫 카드의 이름으로 선다 — 카드가 뒤에 더 서도 같은 자리의 것이다.
  const workCards = (opened: SubSession[]): ReactNode => opened.length > 0 && (
    <div key={`works-${opened[0].id}`} className="work-cards" data-testid="work-cards">
      {opened.map((work) => <WorkCard key={work.id} work={work} />)}
    </div>
  );

  /** 턴과 도구 이름 → 그 턴에서 결과를 둔 마지막 호출의 줄 — 같은 도구의 화면은 마지막 것만 펼쳐 선다. */
  const lastKept = new Map<string, string>();
  for (const { workflowId, key, entry } of rows) {
    if (entry.type === 'toolCall' && (entry as ToolCallEntry).resultKept) lastKept.set(`${workflowId} ${(entry as ToolCallEntry).name}`, key);
  }

  /**
   * 줄 여럿 — 잇달아 부른 도구는 흔적 한 줄로 묶이고(`inline` 이면 부른 것을 그대로 편다 — 연 턴의 판), 날이 바뀐 말 앞에는 날짜가, 일을
   * 맡긴 호출 아래에는 그 일의 카드가 선다.
   */
  const renderRows = (list: Row[], inline = false, placed = placeWorks(works, list.filter(isDrawn))): ReactNode[] => {
    const drawn = list.filter(isDrawn);
    const lastOf = new Map(drawn.map((r) => [r.workflowId, r.key]));
    const { above, moved } = newsPlaces(list, placed, state.workflowId);
    return runsOf(drawn, afterCards(placed)).flatMap((part) => {
      const first = part.rows[0];
      const day = days.get(first.key);
      const opened = part.rows.flatMap((row) => placed.get(row.key) ?? []);
      const ends = first.workflowId !== '' && lastOf.get(first.workflowId) === part.rows[part.rows.length - 1].key;
      const screens = part.tools ? part.rows.filter((r) => (r.entry as ToolCallEntry).screen !== undefined || (r.entry as ToolCallEntry).resultKept) : [];
      // Account cards stand in the conversation, not folded in the work log: the person has to act on them.
      const cards = part.tools ? part.rows.flatMap((r) => {
        const item = accountItemOf(r.entry as ToolCallEntry);
        return item ? [{ key: r.key, item }] : [];
      }) : [];
      return [
        <Fragment key={part.tools ? `progress-${first.key}` : first.key}>
          {day !== undefined && <DayLine at={day} />}
          {moved.has(first.key) ? null : !part.tools ? <div data-row={first.key}>{above.get(first.key)?.map((news) => <WorkReports key={news.key} message={news.entry as UserMessageEntry} />)}{renderBlock(first)}</div>
            : inline ? <div className="tool-list">{part.rows.map((row) => <div key={row.key}>{renderRow(row)}</div>)}</div>
              : <div className={opened.length > 0 ? 'tool-trace-line' : undefined}><ToolTrace rows={part.rows} live={first.workflowId === state.workflowId} now={first.workflowId === state.workflowId ? now : 0}
                open={openLog === first.workflowId} onOpen={actions.openLog} /></div>}
          {screens.map((row) => {
            const call = row.entry as ToolCallEntry;
            return (
              <div key={`screen-${row.key}`}>
                {call.resultKept ? <ToolScreenCard tool={call} workflowId={row.workflowId} last={lastKept.get(`${row.workflowId} ${call.name}`) === row.key} />
                  : <ToolScreen tool={call} />}
              </div>
            );
          })}
          {cards.map((card) => <div key={`account-${card.key}`}><AccountCard item={card.item} /></div>)}
          {part.tools && part.rows.map((row) => boxTurns.has(row.key) && <div key={`boxes-${row.key}`}><DataBoxes turn={boxTurns.get(row.key)!} /></div>)}
        </Fragment>,
        workCards(opened),
        ends && <Fragment key={`files-${first.workflowId}`}>{reportedFiles(first.workflowId)}</Fragment>,
      ];
    });
  };

  /** 한 사람의 대화 — 연달아 물러난 말은 한 줄로 접힌다(말마다 접힌 줄을 내면 걷어낸 자리가 걷어내기 전보다 길어진다). */
  // 줄마다 제 key 로 한 층에 선다 — 묶음의 첫 줄로 key 를 매기면 앞의 것이 이어 설 때 묶음 전체가 새로 선다.
  const renderTimeline = (rows: Row[]): ReactNode => {
    const placed = placeWorks(works, rows.filter((row) => isDrawn(row) && !isRetracted(row)));
    return withRetractedFolded(rows).flatMap<ReactNode>((part) => part.retracted
      ? [<RetractedTrace key={`retracted-${part.rows[0].key}`} rows={part.rows} />] : renderRows(part.rows, false, placed));
  };

  const people = members.map((m) => memberName(m)).join(', ');

  return (
    <div ref={screenRef} className="cv" data-open={otherSide}
      data-workspace-open={fold.shown} data-workspace-full={fold.shown && wasFull.current}
      data-chat-side={prefs.chatSide} data-chat-docked={docked} data-dock-folded={dockFolded}
      data-chat-hidden={fold.shown && (wasFull.current || NARROW.matches)}>
      <section ref={paneRef} id="chatPane" className={cx('chat-pane', empty && 'is-empty')} aria-label={t('session.screen.label')}
        inert={Workspace.isChatHidden() && !docked}>
        <header className={cx('chat-pane-header', titled && 'chat-pane-header--titled')}>
          {/* `‹` 가 서는 대화에는 작업창 단추가 없다 — 기본 채팅으로 돌아가서 연다. 어느 쪽인지 알기 전에도 그리지 않는다: 섰다 사라지면 제목이 튄다. */}
          {(isHome || home.kind === 'new') && <WorkPaneButton unread={workUnread} />}
          {(isHome || home.kind === 'new') && <SessionMascot running={workflowActive} thinking={thinking} tool={tool !== null} asking={waiting.cards.length > 0} failed={error !== ''} answered={answered} />}
          {titled && (
            <>
              {home.kind === 'chat' && (
                <a className="cv-back" href={sessionPath(home.id)} onClick={(e) => backToPlace(home.id, e)} data-testid="back-to-default-chat" aria-label={t('session.back')}
                  data-tooltip={t('session.back')} data-tooltip-pos="bottom"><Icon name="chevronLeft" /></a>
              )}
              <SessionTitle
                title={title ?? state.title}
                known={titleKnown}
                onRename={(next) => run(async () => {
                  const renamed = await renameSession(id, next);
                  setTitle(renamed.title ?? next);
                  announceSessionsChanged();
                })}
              />
            </>
          )}
          {many && (
            <span className="avatar-stack cv-members" data-testid="members" title={people} aria-label={`${t('session.members.label')}: ${people}`}>
              {members.slice(0, 5).map((m) => <Avatar key={m.id} id={m.id} name={m.name} kind={m.kind} />)}
              <span className="cv-members-count" aria-hidden>{members.length}</span>
            </span>
          )}
          <UniverseMark universeId={pin?.universeId} mine={universeIds} />
          <OrchestratorMark orchestrator={pin?.orchestrator} several={offersSettled ? stood.length > 1 : null} />
          <span className="cv-grow" />
          {/* 도는 턴은 입력칸의 멈춤 단추가, 답을 기다리는 것은 그 위의 카드가 말한다. 턴이 끝난 뒤 남은 작업만 말할 곳이 여기뿐이다. */}
          {inBackground && (
            <Button variant="ghost" size="sm" onClick={toggleBackground} aria-expanded={openBackground} data-testid="phase"
              data-tooltip={t('background.open')} data-tooltip-pos="bottom">
              <StatusBadge tone={PHASE_TONE.background}>{t(PHASE_TEXT.background)}</StatusBadge>
            </Button>
          )}
          <InquiryPurposeChip />
          <UndeclaredInquiriesButton />
        </header>
        <ChatDock input={inputRef} status={waiting.cards.length > 0 ? (
          <button type="button" className="chat-dock__button chat-dock__waiting" data-testid="dock-waiting" onClick={() => {
            Workspace.askInDock(true);
            // 접힌 몸은 inert 다 — 펴서 그린 뒤에야 포커스를 받는다.
            requestAnimationFrame(() => dockRef.current?.open());
          }}>{t('waiting.count', { count: waiting.cards.length })}</button>
        ) : !many && state.phase !== 'idle' && (state.phase !== 'background' || inBackground) && (
          <StatusBadge tone={PHASE_TONE[state.phase] ?? 'neutral'} data-testid="dock-phase">{t(PHASE_TEXT[state.phase])}</StatusBadge>
        )} />
        {connection === 'reconnecting' && (
          <div className="cv-line cv-conn"><Alert tone="warning" compact>{t('session.connection.reconnecting')}</Alert></div>
        )}
        <div id="chatBody" className="chat-body" ref={bodyRef} inert={dockFolded}>
          <div id="messageArea" className="chat-message-area" ref={areaRef} data-past={!caughtUp || state.earlier !== undefined ? 'comes' : undefined}>
            <div id="messageContainer" className="chat-message-container" ref={containerRef}>
              {empty ? (
                <div id="emptyState" className="chat-empty-state">
                  <h1 className="chat-empty-heading">{words.ready ? words.emptyHeading ?? t('chat.empty.heading') : ''}</h1>
                </div>
              ) : (
                <PastDrawn.Provider value={pastDrawn}>
                <SessionReactions.Provider value={sessionReactions}>
                <KeptFiles.Provider value={keptFiles}>
                <Quoting.Provider value={quote}>
                <StoodWaiting.Provider value={stoodWaiting}>
                <div ref={topRef} aria-hidden="true" />
                <div ref={listRef} id="messageList" className={cx('message-list message-list--chips', !many && 'message-list--talk')}
                  onClickCapture={(e) => { if (isHome && areaRef.current) pressed.current = pressedIn(areaRef.current, e) ?? pressed.current; }}>
                  {(opening || seeking) && <Loading center text={t('session.connection.connecting')} />}
                  {brief !== null && !opening && start === 0 && <BriefBox brief={brief} />}
                  {seeking ? null : many
                    ? spoken.slice(start).map((line) => line.kind === 'row' ? (
                      <Fragment key={line.row.key}>{renderRows([line.row])}</Fragment>
                    ) : (
                      <div key={`workflow-${line.group.workflowId}`} className="cv-turn-row" data-open={openWorkflow === line.group.workflowId}>
                        {line.group.opener && renderRow(line.group.opener)}
                        <WorkflowBar
                          group={line.group}
                          members={members}
                          running={line.group.workflowId === state.workflowId}
                          onOpen={() => showWorkflow(line.group.workflowId)}
                        />
                        {reportedFiles(line.group.workflowId)}
                        {workCards(works.filter((work) => work.openedByWorkflowId === line.group.workflowId))}
                      </div>
                    ))
                    : renderTimeline(talk.slice(start))}
                  {cutOff && !seeking && ahead.length === 0 && (
                    // 같은 대화에 이어 가는 말 — 직접 친 질문과 같은 길이라 서버가 끊긴 턴의 맥락을 되살려 새 턴으로 돈다.
                    <div className="cv-line">
                      <Button variant="secondary" size="sm" data-testid="cut-off-resume"
                        onClick={() => { void send(t('session.cutOff.resumeText')); }}>{t('session.cutOff.resume')}</Button>
                    </div>
                  )}
                  {!seeking && followUps && (
                    <FollowUps
                      key={followUps.id}
                      entry={followUps}
                      leaving={saidNext}
                      onSend={(q) => {
                        // 거절될 클릭은 화면을 그대로 둔다 — 입력칸을 바꾼 뒤 거절되면 쓰던 글만 사라진다.
                        if (uploading.length > 0) {
                          showAlert(t('chat.uploadInProgress'), 'warning');
                          return;
                        }
                        void send(q);
                      }}
                      onEdit={(q) => {
                        // web_quvi QuestionInput.fill — 문장을 넣고 끝에 커서를 두어 멈춘다. 보내지 않는다.
                        writeDraft(id, q);
                        requestAnimationFrame(() => {
                          inputRef.current?.focus();
                          inputRef.current?.setSelectionRange(q.length, q.length);
                        });
                      }}
                    />
                  )}
                  {ahead.map((s) => (
                    <div key={s.key}><UserMessage message={{ type: 'userMessage', id: s.key, text: s.text, at: s.at, attachments: s.files }} /></div>
                  ))}
                  {!seeking && queued.map((q, i) => {
                    // 같은 말을 두 번 보냈으면 몇 번째인지로 가른다 — 앞의 것이 빠져도 남은 말의 버튼이 포커스를 지킨다.
                    const key = `waiting-${queued.slice(0, i).filter((x) => x.text === q.text).length}-${q.text}`;
                    return (
                      <div key={key} data-testid="waiting-message">
                        <UserMessage message={{ type: 'userMessage', id: key, text: q.text, spoken: q.spoken, attachments: q.files?.map((name) => ({ name, size: keptFiles.kept.get(name) })) }} waiting={{ busy: withdrawing, last: i === lastBack,
                          onSendNow: i === queued.length - 1 && state.workflowId !== null && state.waiting.length > 0 ? () => void sendWaiting() : undefined,
                          sending: sendingNow || stoppingTurn,
                          onWithdraw: q.withdrawable ? (edit) => void withdraw(q.text, edit) : undefined }} />
                      </div>
                    );
                  })}
                  {((thinking && (!unsaidYet || ahead.length > 0 || queued.length > 0)) || (ahead.length > 0 && !workflowActive)) && !many && !seeking && <Thinking />}
                </div>
                </StoodWaiting.Provider>
                </Quoting.Provider>
                </KeptFiles.Provider>
                </SessionReactions.Provider>
                </PastDrawn.Provider>
              )}
              <ScrollDownButton id="scrollToBottomBtn" shown={scroll.shown} onClick={() => scroll.toBottomNow()} />
            </div>
          </div>
          {note && <div className="cv-line"><Alert tone="info" compact>{note}</Alert></div>}
          {error && <div className="cv-line"><Alert tone="error" compact>{error}</Alert></div>}
          <WaitingDock ref={dockRef} state={waiting} sessionId={id} named={isHome} strip={docked} onAmend={fillComposer} fileCard={fileCard}
            canvas={canvas} />
          <DraftQuestionInput
            draftKey={id}
            onSend={(typed) => void send(typed)}
            empty={empty}
            members={many ? members : []}
            running={workflowActive}
            stopping={stoppingTurn}
            onStop={stopTurn}
            canAttach={offers.attachments}
            images={offers.imageAttachments}
            recheckImages={recheckImages}
            attachmentLimits={offers.attachmentLimits}
            openData={WorkspaceList.offered() ? {
              label: t(DbSqlPane.hidden ? 'chat_page.panel.openSavedData' : 'chat_page.panel.openData'), run: () => WorkspaceList.openData(),
            } : undefined}
            attached={inComposer}
            kept={keptBelow}
            uploading={uploading}
            onSendNow={workflowActive ? (typed) => void sendNow(typed) : undefined}
            onEditWaiting={lastBack < 0 ? undefined : () => void withdraw(queued[lastBack].text, true)}
            onAttach={(files) => {
              // 전체 화면이거나 띠가 접혀 있으면 놓은 파일의 칩이 보이지 않는다.
              Workspace.showComposer();
              void attach(files);
            }}
            onNoRoom={(reasons) => setAttachmentsNotice(reasons.join(' '))}
            onDetach={(name) => void detach(name)}
            onCancelUpload={cancelUpload}
            chip={pin && (
              <AnswerPicker disabled={repinning || workflowActive}
                orchestrator={pin.orchestrator === undefined ? undefined
                  : { available: stood, value: pin.orchestrator, fallback: offers.orchestrators?.default, onChoose: (o) => void move(o) }}
                model={{
                  effort: pin.effort ?? null, accountDefault: null, orchestrator: pin.orchestrator,
                  offered: { ...offeredModels, mine: undefined }, model: pin.model ?? null, sandbox, onChoose: (c) => void repin(c),
                }} />
            )}
            inputRef={inputRef}
            submitRef={submitRef}
            status={<MyContextStatus universeId={pin?.universeId} known={pin !== null} />}
            words={words}
          />
        </div>
        <ChatPaneGrip pane={paneRef} host={screenRef} side={prefs.chatSide} />
      </section>
      {attachmentsNotice !== null && (
        <AttachmentsModal files={[...keptBelow, ...attached]} notice={attachmentsNotice} onClose={() => setAttachmentsNotice(null)}
          onRemove={async (name) => { await detach(name); setAttachmentsNotice((n) => n && ''); }} />
      )}
      <WorkspacePanel canvas={canvas} panelRef={fold.ref} shown={fold.shown} answerOf={answerOf} />
      {shown !== undefined && (
        <WorkflowPanel
          group={shown}
          running={shown.workflowId === state.workflowId}
          thinking={shown.workflowId === state.workflowId && thinking}
          canShare={shareable.has(shown.workflowId)}
          onShare={() => run(() => shareWorkflow(id, shown.workflowId))}
          onClose={() => setOpenWorkflow(null)}
          renderRows={(list) => renderRows(list, true)}
          renderRow={renderRow}
        />
      )}
      {openLog !== null && shown === undefined && (
        <WorkLog entries={drawnEntries} workflowId={openLog} sessionTitle={title ?? state.title} live={openLog === state.workflowId} renderTool={renderRow}
          onClose={() => setOpenLog(null)} />
      )}
      {openBackground && (
        <BackgroundPanel key={id} sessionId={id} revision={state.updates}
          onRead={(running) => setNoneAt(running ? null : state.updates)} onClose={() => setOpenBackground(false)} />
      )}
    </div>
  );
}

const NONE: ReadonlySet<string> = new Set();

const lineOfRow = (row: Row): Line => ({ key: row.key, workflowId: row.workflowId, light: row.entry.type === 'toolCall' || isSilent(row) });
const lineOf = (line: ReturnType<typeof timelineOf>['lines'][number]): Line => (line.kind === 'row' ? lineOfRow(line.row)
  : { key: `workflow-${line.group.workflowId}`, workflowId: line.group.workflowId, light: false });

/** 같은 날, 사람의 말이 끼기 전에 글이 있는 에이전트 말풍선이 뒤에 더 서는 말풍선들 — 시각을 세우지 않는다. */
function timeless(rows: Row[], days: ReadonlyMap<string, unknown>): ReadonlySet<string> {
  const out = new Set<string>();
  let followed = false;
  for (let i = rows.length - 1; i >= 0; i--) {
    const { key, entry } = rows[i];
    if (entry.type === 'userMessage' || (entry.type === 'question' && (entry as QuestionEntry).answer)) followed = false;
    else if (entry.type === 'agentMessage' && answerTextOf((entry as AgentMessageEntry).text) !== '') {
      if (followed) out.add(key);
      followed = true;
    }
    if (days.has(key)) followed = false;
  }
  return out;
}

/** 연달아 물러난 말은 한 묶음, 그 사이의 줄들은 한 묶음씩. */
function withRetractedFolded(rows: Row[]): { retracted: boolean; rows: Row[] }[] {
  const out: { retracted: boolean; rows: Row[] }[] = [];
  for (const row of rows) {
    const gone = isRetracted(row);
    const last = out[out.length - 1];
    if (last && last.retracted === gone) last.rows.push(row);
    else out.push({ retracted: gone, rows: [row] });
  }
  return out;
}

/**
 * 공유할 수 있는 턴 — 끝났고 에이전트 메시지가 요청자만 보는 채로 있는 턴. 사람이 하나뿐인 대화는 `requester` 항목이 없어 늘
 * 비어 있다.
 */
function shareableWorkflows(entries: Row[], runningWorkflow: string | null): Set<string> {
  const out = new Set<string>();
  for (const r of entries) {
    if (r.workflowId === '' || r.workflowId === runningWorkflow) continue;
    if (r.entry.type === 'agentMessage' && (r.entry as { visibility?: string }).visibility === 'requester') out.add(r.workflowId);
  }
  return out;
}

/** 에이전트 턴의 한 줄 — 누가 답했고 몇 개이며 마지막이 무엇인지. 누르면 옆 판에서 그 턴을 연다. */
function WorkflowBar({ group, members, running, onOpen }: { group: WorkflowGroup; members: Member[]; running: boolean; onOpen: () => void }) {
  const count = itemsOf(group).length;
  if (count === 0 && !running) {
    // 다른 사람이 부른 에이전트의 답은 그 사람에게만 온다 — 이 사람에게는 아무 항목도 오지 않는다.
    return <p className="cv-bar cv-bar--hidden" data-testid={`workflow-${group.workflowId}`}>{t('workflow.hiddenFromYou')}</p>;
  }
  const authors = new Map<string, Author>();
  for (const r of group.rows) {
    const a = (r.entry as { author?: Author }).author;
    if (a && !authors.has(a.id)) authors.set(a.id, a);
  }
  const preview = previewOf(group);
  return (
    <button type="button" className="cv-bar" data-testid={`workflow-${group.workflowId}`} onClick={onOpen}>
      <span className="cv-bar-line">
        <span className="avatar-stack">
          {[...authors.values()].slice(0, 3).map((a) => {
            const known = members.find((m) => m.id === a.id);
            return <Avatar key={a.id} id={a.id} name={a.name ?? known?.name} kind={a.kind} size="sm" />;
          })}
        </span>
        <b className="cv-bar-count">{t('workflow.items', { count })}</b>
        {running && <StatusBadge tone="warning">{t('session.phase.running')}</StatusBadge>}
        {group.rows.some(isStopMark) && <StatusBadge tone="neutral">{t('session.stopped')}</StatusBadge>}
        {requesterOnly(group) && <Pill rounded>{t('session.visibility.requester')}</Pill>}
        <Icon name="chevronRight" size="sm" className="cv-bar-go" />
      </span>
      {preview !== '' && <span className="cv-bar-preview">{preview}</span>}
    </button>
  );
}

interface WorkflowPanelProps {
  group: WorkflowGroup;
  running: boolean;
  thinking: boolean;
  canShare: boolean;
  onShare: () => void;
  onClose: () => void;
  renderRows: (rows: Row[]) => ReactNode;
  renderRow: (row: Row) => ReactNode;
}

/** 열린 턴 — 머리는 한 줄(물은 말 · 보이는 범위 · 닫기), 아래는 그 턴의 항목 전부. */
function WorkflowPanel({ group, running, thinking, canShare, onShare, onClose, renderRows, renderRow }: WorkflowPanelProps) {
  const opener = group.opener?.entry as UserMessageEntry | undefined;
  const title = opener ? firstLine(opener.text) : t('workflow.label');
  return (
    <aside className="cv-turn" aria-label={t('workflow.label')} data-testid="workflow-panel">
      <header className="cv-turn-head">
        <b className="cv-turn-title" title={title}>{title}</b>
        {requesterOnly(group) && <Pill rounded data-testid="only-you">{t('session.visibility.requester')}</Pill>}
        {canShare && (
          <Button variant="secondary" size="sm" data-testid="share-workflow" onClick={onShare}>{t('session.share')}</Button>
        )}
        <Button variant="ghost" size="sm" square data-looks="keeps" onClick={onClose} aria-label={t('workflow.close')} data-tooltip={t('workflow.close')}>
          <Icon name="close" />
        </Button>
      </header>
      <div className="message-list cv-turn-items">
        {group.opener && <div>{renderRow(group.opener)}</div>}
        <div className="cv-divider" aria-hidden>{t('workflow.items', { count: itemsOf(group).length })}</div>
        {renderRows(group.rows)}
        {thinking && <Thinking />}
        {running && !thinking && <Loading running />}
      </div>
    </aside>
  );
}

// 알림(info)은 대화 줄 사이에서 소리 내지 않게 회색이다 — 색은 경고·오류에만.
const NOTICE_TONE: Record<string, AlertTone> = {
  warn: 'warning',
  error: 'error',
};

interface EntryProps {
  row: Row;
  showAuthor: boolean;
  members: Member[];
  live: boolean;
  signal: Parameters<typeof ToolCard>[0]['signal'];
  /** 이 호출이 맡긴 질문이면 데이터 에이전트가 그새 지난 단계. */
  steps?: ToolStep[];
  /** 보는 사람. */
  me?: string;
  /** 이 답의 값을 채운 문장과, 글이 id 로 가리킬 수 있는 이 대화의 문장 모두 — 답 안에 서는 카드가 여기서 나온다. */
  own?: DataResponseEntry[];
  cards: CardBook['byId'];
  /** 도는 턴의 도구 호출에만 흐르는 시각 — 다른 줄은 0 이라 초마다 다시 그려지지 않는다. */
  now: number;
  stopping: boolean;
  /** 이 도구만 끊을 수 있는 대화인가 — 아니면 단추가 없다. */
  canStop: boolean;
  /** 이 에이전트 메시지가 턴의 답이면 그 턴의 마지막 성공 표 — 「이렇게 이해했어요」 줄이 맨 위에 선다. */
  answer?: AnswerTable;
  /** 이 줄이 끝난 턴의 답(또는 답 없이 끝난 턴의 마지막 줄)이면 그 턴 — 데이터 상자가 그 아래 선다. */
  turn?: Turn;
  /** 「표 위치」가 대화 — 답에 마지막 성공 항목의 표도 선다. */
  inCard: boolean;
  /** 뒤에 이어지는 말풍선이 있다 — 시각을 세우지 않는다. */
  quiet?: boolean;
  sessionId: string;
  actions: RowActions;
  /** `page` — 답이 Canvas 에 낸 페이지의 상자다: 이 사람이 읽을 수 없으면 열리지 않는다. */
  fileCard: (name: string, size?: number, testId?: string, page?: boolean) => ReactNode;
  /** `canvas` 줄의 파일 크기. */
  canvasSize?: number;
  /** 이 말부터 고친 문장으로 다시 물을 수 있다 — 사람이 여럿인 대화에는 연필이 없다(남의 말을 물리지 않는다). */
  editable: boolean;
  /** 질문의 답이 된 말이면 화면에 설 글. */
  shown?: string;
  /** 이 질문의 답이 말로 따로 섰다. */
  answeredBelow: boolean;
  /** 사람이 여럿인 대화의 질문이면 그 턴을 일으킨 사람 — 답은 그 사람만 한다. */
  requester?: Author;
}

/** 줄이 화면에 시키는 일 — 대화가 서 있는 동안 같은 객체다. */
interface RowActions {
  stop: (row: Row) => void;
  /** 이 줄의 턴 안의 다른 도구 호출이 낸 `n` 번째 표 — 답에 서는 표가 그 호출의 것이다. */
  readItem: (row: Row, toolId: string, n: number, offset: number) => Promise<TablePage>;
  /** 「조회 기준 전체 ›」 — 그 답의 탭을 열고 「조회 정보」를 펼친다. */
  openResult: (target: { workflowId: string; index: number | null }) => void;
  ask: (question: string) => void;
  fill: (question: string) => void;
  /** 이 말부터 고친 문장으로 다시 묻는다. */
  edit: (row: Row, edited: string) => void;
  openLog: (workflowId: string) => void;
  reveal: (name: string) => void;
  openFile: (name: string, size?: number) => void;
}

function sameTurn(a: Turn, b: Turn): boolean {
  return sameFields(a, b, (x, y) => Object.is(x, y) || (Array.isArray(x) && Array.isArray(y)
    && sameList(x, y, (p, q) => Object.is(p, q) || (typeof p === 'object' && typeof q === 'object' && sameFields(p, q)))));
}

const NO_CARDS: DataResponseEntry[] = [];
const NO_CARD_BOOK: CardBook['byId'] = new Map();

// memo — 스트림 사건 하나는 줄 하나를 바꾼다. 새 props 는 바뀌지 않은 줄에서 같은 값이어야 한다(useKeptMap·RowActions).
const EntryView = memo(function EntryView(props: EntryProps) {
  const {
    row, showAuthor, members, live, signal, steps, me, own = NO_CARDS, cards, now, stopping, canStop, answer, turn, inCard, sessionId, actions,
    fileCard, canvasSize, editable, quiet, shown, answeredBelow, requester,
  } = props;
  const entry = row.entry;
  // 답이 아닌 줄(답 없이 끝난 턴의 마지막 줄)에도 상자가 선다 — 그 표들은 멈추기 전까지 받은 조회다. 도구 호출의 것은 흔적 줄 아래에 선다.
  if (turn && entry.type !== 'agentMessage' && entry.type !== 'toolCall') {
    return (
      <>
        <EntryView {...props} turn={undefined} />
        <DataBoxes turn={turn} />
      </>
    );
  }
  switch (entry.type) {
    case 'userMessage': {
      const m = entry as UserMessageEntry;
      if (m.origin === 'report') return <WorkReports message={m} />;
      if (m.origin === 'waited') return <WaitNews />;
      if (showAuthor && (me === undefined || m.author?.id !== me)) {
        return (
          <Said author={m.author} members={members} at={m.at} files={<SentFiles message={m} />} text={shown ?? m.text}>
            {m.text !== '' && <SaidWords text={shown ?? m.text} />}
          </Said>
        );
      }
      return <UserMessage message={m} shown={shown} onEdit={editable ? (edited) => actions.edit(row, edited) : undefined} />;
    }
    case 'agentMessage': {
      const m = entry as AgentMessageEntry;
      const primary = turn ? lastSuccessItem(turn.tables.map((x) => x.head)) : null;
      const reading = answer && (
        <AnswerReading breakdown={answer.head.queryBreakdown} onAsk={actions.ask} onFill={actions.fill}
          onOpenAll={turn && primary ? () => actions.openResult({ workflowId: turn.workflowId, index: positionOf(turn, primary) })
            : () => revealBreakdown(answer.foldId)} />
      );
      // 답의 표 — 「표 위치」가 대화일 때만, 마지막 성공 항목 하나. 되물음·멈춘 답에는 없다. 나머지는 결과 패널의 탭에 있다.
      const at = turn && primary && inCard && !turn.stopped ? turn.tables.find((x) => x.head === primary) : undefined;
      const table = at && (
        <ResultItem head={at.head} read={(offset) => actions.readItem(row, at.toolId, at.n, offset)} testId={`table-${at.toolId}-${at.n}`}
          foldId={tableFoldId(at.toolId, at.n)} />
      );
      const boxes = turn && <DataBoxes turn={turn} />;
      if (showAuthor) {
        return (
          <SaidAnswer author={m.author} members={members} message={m} live={live} own={own} cards={cards} reading={reading} table={table} boxes={boxes} />
        );
      }
      return <AgentMessage message={m} live={live} own={own} cards={cards} reading={reading} table={table} boxes={boxes} quiet={quiet} />;
    }
    case 'dataResponse':
      // 답 없이 끝난 턴의 카드 — 답 안에 설 자리가 없어 카드만 선다. 도는 턴과 답이 있는 턴의 카드는 줄로 오지 않는다.
      return (
        <div className="message-agent">
          <div className="message-agent-card">
            <div className="message-agent-content"><DataResponseCard data={entry as DataResponseEntry} /></div>
          </div>
        </div>
      );
    case 'toolCall':
      return (
        <ToolCard tool={entry as ToolCallEntry} live={live} signal={signal} steps={steps} now={now} stopping={stopping}
          onStop={canStop ? () => actions.stop(row) : undefined} />
      );
    case 'question': {
      const q = entry as QuestionEntry;
      const saidBy = (author: Author | undefined) => (words: ReactNode, text: string) => (
        <Said author={author} members={members} text={text}>{words}</Said>
      );
      const mine = !showAuthor || q.visibility === 'requester' || (me !== undefined && requester?.id === me);
      // 끝난 턴의 질문은 스트림에 열린 채로 남는다 — 답할 곳이 없으므로 물은 글만 선다.
      return (
        <AnsweredQuestion question={looksWaiting(q) ? { ...q, state: 'stale' } : q} answeredBelow={answeredBelow}
          drawAsked={showAuthor && q.author?.kind === 'agent' ? saidBy(q.author) : undefined} drawAnswer={mine ? undefined : saidBy(requester)} />
      );
    }
    case 'confirmation':
      return <ConfirmationCard sessionId={sessionId} onDecide={async () => false} fileCard={fileCard}
        confirmation={looksWaiting(entry) ? { ...(entry as ConfirmationEntry), state: 'closed' } : entry as ConfirmationEntry} />;
    case 'notice': {
      const n = entry as NoticeEntry;
      if (n.code === 'agent.said') {
        return (
          <CalledFor notice={n}>
            <AgentMessage message={{ type: 'agentMessage', id: n.id, text: n.detail ?? n.text, at: n.at }} live={false} own={NO_CARDS} cards={NO_CARD_BOOK} />
          </CalledFor>
        );
      }
      const said = (
        <WithConnectCards text={noticeText(n)}>
          {(text) => <Alert tone={NOTICE_TONE[n.level] ?? 'neutral'} compact data-level={n.level}>{linkify(text)}</Alert>}
        </WithConnectCards>
      );
      return n.sessionId === undefined ? said : <CalledFor notice={n}>{said}</CalledFor>;
    }
    case 'voiceTalk':
      return <VoiceTalk talk={entry as VoiceTalkEntry} person={showAuthor ? talkerOf(entry as VoiceTalkEntry, me, members) : undefined} />;
    case 'compaction':
      return <SaidMark role="status">{t('session.compaction')}</SaidMark>;
    case 'file':
      return fileCard((entry as FileEntry).name, (entry as FileEntry).size, `file-${entry.id}`);
    case 'plan':
      return <PlanBox plan={entry as PlanEntry} />;
    case 'canvas':
      return fileCard((entry as CanvasEntry).name, canvasSize, `canvas-${entry.id}`, true);
    case 'canvasLook':
    case 'followUps':
      return null;
    default: {
      const answered = answeredIn(entry);
      if (answered) return <AnsweredCard item={answered} />;
      // 모르는 종류는 버리지 않고 이름만 보인다.
      return <Alert tone="neutral" compact>{t('session.unknownEntry', { type: entry.type })}</Alert>;
    }
  }
});

/** 바로 앞에 그린 화면에서 기다리던 말들. */
const StoodWaiting = createContext<{ readonly current: string[] }>({ current: [] });

/** 도는 답이 아직 받지 않은 말의 표시와 손잡이. */
interface Waiting {
  /** 말 하나를 거두는 중이다. */
  busy: boolean;
  /** ↑ 가 고치는 말이다. */
  last: boolean;
  /** 거둔다 — `edit` 면 입력칸으로. 없으면 거둘 수 없는 말이라 버튼이 없다. */
  onWithdraw?: (edit: boolean) => void;
  /** 기다리는 말을 모두 지금 보낸다 — 마지막 말에만 있다. */
  onSendNow?: () => void;
  /** 보내거나 멈추는 중이다. */
  sending: boolean;
}

/**
 * 물은 말 — 오른쪽의 푸른 말풍선. 곁에 시각이 서고, 다가가면 그 위에 복사·고치기 손잡이가 뜬다.
 *
 * @param shown 원래 글과 달리 보일 글 — 고치는 것은 원래 글이다
 * @param waiting 있으면 대기 메시지다 — 점선 말풍선이고, 곁에는 시각과 손잡이 대신 「대기」와 고치기·취소가 선다
 */
/** 보이스로 한 부탁이라는 표시 — 말한 그대로는 같은 대화의 「보이스로 나눈 말」에 있다. */
function Spoken() {
  return <span className="said-spoken__mark" data-testid="spoken" title={t('session.message.spoken')}><Icon name="audioLines" size="sm" label={t('session.message.spoken')} /></span>;
}

interface SessionReactionsValue {
  of: (entryId: string, initial?: MessageReaction[]) => MessageReaction[] | undefined;
  /** `add` 가 없으면 토글이다. */
  react: (entryId: string, emoji: string, add?: boolean) => void;
}
const SessionReactions = createContext<SessionReactionsValue | null>(null);

function UserMessage({ message: m, shown, onEdit, waiting }: { message: UserMessageEntry; shown?: string; onEdit?: (text: string) => void; waiting?: Waiting }) {
  const [copied, copy] = useCopy();
  const [editing, setEditing] = useState(false);
  const label = copied ? t('chat.copied') : t('chat.copy');
  const relayed = m.origin === 'relayed';
  // 기본 채팅이 전한 말의 첫 줄은 에이전트에게 유래를 알리는 글이다 — 사람에게는 표시가 대신 말한다.
  const text = shown ?? (relayed ? m.text.split('\n').slice(1).join('\n').trim() : m.text);
  const rx = useContext(SessionReactions);
  const currentReactions = rx ? rx.of(m.id, m.reactions) : m.reactions;
  const bubbleReactions: BubbleReactions | undefined = !waiting && rx ? {
    mine: new Set((currentReactions ?? []).filter((r) => r.mine).map((r) => r.emoji)),
    onPick: (emoji) => rx.react(m.id, emoji, true),
  } : undefined;
  const menu = useBubbleMenu(text, useQuoting(text), undefined, bubbleReactions);
  const stood = useContext(StoodWaiting);
  const [settles] = useState(() => !waiting && stood.current.some((w) => sameWords(w, m.text)));
  const wordsId = useId();
  return (
    <div data-find-kind="question" className={cx('message-user', editing && 'message-user--editing')}>
      <SentFiles message={m} />
      {relayed && <span className="said-by" data-testid="relayed">{t('session.message.relayed')}</span>}
      {(text !== '' || onEdit) && (
        <div className={cx('said-line', waiting ? 'said-line--waiting' : 'said-line--mine')}>
          {waiting && (
            <div className="said-side">
              <span className="said-spoken">{m.spoken && <Spoken />}<span className="message-waiting-tag">{t('chat.input.steerQueued')}</span></span>
              {waiting.onWithdraw && (
                <div className="message-user-actions message-waiting-actions">
                  {!m.spoken && (
                    <button type="button" disabled={waiting.busy} data-testid="edit-waiting"
                      title={t(waiting.last ? 'chat.input.withdrawEditKey' : 'chat.input.withdrawEdit')}
                      aria-label={t('chat.input.withdrawEdit')} aria-describedby={wordsId} onClick={() => waiting.onWithdraw?.(true)}>
                      <Icon name="edit" />
                    </button>
                  )}
                  <button type="button" disabled={waiting.busy} data-testid="cancel-waiting"
                    title={t('chat.input.withdraw')} aria-label={t('chat.input.withdraw')} aria-describedby={wordsId}
                    onClick={() => waiting.onWithdraw?.(false)}>
                    <Icon name="close" />
                  </button>
                </div>
              )}
            </div>
          )}
          {text !== '' && (
            <div id={waiting && wordsId} {...menu.bubble}
              className={cx('message-user-bubble bubble-touch', waiting && 'message-user-bubble--waiting', settles && 'message-user-bubble--settling')}>
              <SaidWords text={text} own={(words) => <p>{words}</p>} />
            </div>
          )}
          {!waiting && (
            <div className="said-side">
              <div className="message-user-actions">
                {text !== '' && (
                  <button type="button" className={cx('message-copy-btn', copied && 'is-copied')} title={label} aria-label={label}
                    onClick={() => copy(text)}>
                    <Icon name={copied ? 'check' : 'copy'} />
                  </button>
                )}
                {/* 연필 — 이 말부터 걷어내고 고친 문장으로 다시 묻는다(web_quvi message-renderer.js attachBubbleActions). */}
                {onEdit && (
                  <button type="button" className="message-edit-btn" title={t('session.edit.button')} aria-label={t('session.edit.button')}
                    data-testid="edit-question" onClick={() => setEditing(true)}>
                    <Icon name="edit" />
                  </button>
                )}
              </div>
              {m.spoken ? <span className="said-spoken"><Spoken /><SaidAt at={m.at} /></span> : <SaidAt at={m.at} />}
            </div>
          )}
        </div>
      )}
      {waiting?.onSendNow && (
        <Button variant="ghost" size="xs" className="message-send-now" disabled={waiting.sending} data-testid="send-waiting-now"
          title={t('chat.input.sendNowKey')} onClick={waiting.onSendNow}>
          {t('chat.input.sendNow')}
        </Button>
      )}
      {editing && onEdit && (
        <QuestionEditor original={m.text} onCancel={() => setEditing(false)}
          onSend={(edited) => { setEditing(false); onEdit(edited); }} />
      )}
      <ReactionBar reactions={currentReactions} onToggle={rx ? (emoji) => rx.react(m.id, emoji) : undefined} align="right" showCount={false} />
      {menu.menu}
    </div>
  );
}

/** 지난 말을 다 그렸는가 — 그 뒤에 서는 답은 지금 온 것이다. */
const PastDrawn = createContext<{ readonly current: boolean }>({ current: false });

/** 말 아래 칩이 아직 대화에 있는 파일인지와 그 파일을 여는 길, 첨부 목록을 여는 길 — 말 줄까지 props 로 내리지 않는다. */
const KeptFiles = createContext<{
  sessionId: string; kept: ReadonlyMap<string, number | undefined>;
  /** 대화의 파일 목록을 물어본 답이 왔는가. */
  known: boolean;
  open: (name: string, size?: number) => void;
  list: () => void;
}>({ sessionId: '', kept: new Map(), known: true, open: () => undefined, list: () => undefined });

/**
 * 이 말에 붙인 파일 — 말풍선 위의 칩(web_quvi AttachmentManager.sentList). 그림은 보낸 직후에도 다시 연 뒤에도 작업 공간에서 읽은
 * 썸네일이다. 대화에 남은 파일만 읽는다: 내린 파일과, 읽을 수 없는 다른 참가자에게는 이름이다.
 */
function SentFiles({ message: m }: { message: UserMessageEntry }) {
  const { sessionId, kept, known, open, list } = useContext(KeptFiles);
  const stands = m.attachments?.some((a) => kept.has(a.name)) === true;
  const menu = useBubbleMenu('', undefined, stands ? { label: t('session.attachments.open'), icon: 'paperclip', run: list } : undefined);
  if (!m.attachments || m.attachments.length === 0) return null;
  return (<>
    <AttachmentChipList sent data-testid={`sent-${m.id}`} {...menu.bubble}>
      {m.attachments.map((a) => {
        // 목록이 오기 전에는 그림의 자리만 비워 둔다 — 작은 칩으로 섰다가 커지면 대화를 다시 열 때마다 화면이 튄다.
        if (!known && mayBePicture(a.name, a.size)) return <AttachmentChip key={a.name} kind="image" large name={a.name} size={a.size} />;
        const chip = <AttachmentChip key={a.name} name={a.name} size={a.size} opens={a.name}
          onOpen={kept.has(a.name) ? () => open(a.name, kept.get(a.name)) : undefined} />;
        return !kept.has(a.name) ? chip : (
          <PictureFile key={a.name} name={a.name} size={a.size} source={fileAddress(sessionId, a.name)} read={() => readFile(sessionId, a.name)}
            onOpen={() => open(a.name, kept.get(a.name))}>
            {chip}
          </PictureFile>
        );
      })}
    </AttachmentChipList>
    {menu.menu}
  </>);
}

/**
 * 답 — 왼쪽의 회색 말풍선. 에이전트가 나눈 답은 말풍선 여럿이지만 답 하나다: 시각은 맨 아래에 한 번 선다.
 *
 * @param table 답의 표(「표 위치」가 대화일 때) — 글 아래에 선다.
 * @param boxes 데이터 상자 자리 — 말풍선 아래.
 */
function AgentMessage({ message: m, live, own, cards, reading, table, boxes, quiet }: {
  message: AgentMessageEntry; live: boolean; own: DataResponseEntry[]; cards: CardBook['byId']; reading?: ReactNode; table?: ReactNode;
  boxes?: ReactNode; quiet?: boolean;
}) {
  const past = useContext(PastDrawn);
  // 보는 앞에서 온 답만 떠오른다 — 대화를 열 때마다 옛 답이 함께 떠오르면 화면이 깜빡인다.
  const [arrives] = useState(() => live && past.current);
  return (
    <div className={cx('message-agent', arrives && 'animate-fade-in')}>
      <div className="message-agent-card">
        <AnswerBubbles message={m} live={live} own={own} cards={cards} reading={reading} table={table} at={quiet ? undefined : m.at} />
        {boxes}
      </div>
    </div>
  );
}

/**
 * 답 하나의 말풍선들. 흐르는 답은 타자기로 찍히고(web_quvi stream-handler.js) 끝난 답은 한 번에 선다. 값을 채운 문장은 답 글이 가리킨
 * 자리에 서고, 가리키지 않은 것은 첫 말풍선의 글보다 앞에 선다(web_quvi response-display.js).
 */
function AnswerBubbles({ message: m, live, own, cards, reading, table, at, many = false }: {
  message: AgentMessageEntry; live: boolean; own: DataResponseEntry[]; cards: CardBook['byId']; reading?: ReactNode; table?: ReactNode;
  at: number | undefined; many?: boolean;
}) {
  const typed = useTypewriter(m.text, live);
  const bubbles = bubblesOf(live ? typed : m.text, live);
  const last = bubbles.length - 1;
  // 복사하는 것은 답 전체의 글이다 — 카드와 표지는 빠진다(web_quvi 도 글만 복사한다).
  const whole = live && many ? '' : answerTextOf(live ? typed : m.text);
  const rx = useContext(SessionReactions);
  const currentReactions = rx ? rx.of(m.id, m.reactions) : m.reactions;
  const onReact = !live && rx ? (emoji: string, add?: boolean) => rx.react(m.id, emoji, add) : undefined;
  return (
    <>
      {bubbles.map((text, i) => (
        <AnswerBubble key={i} text={text} whole={whole} last={i === last} live={live} many={many} at={i === last ? at : undefined} reading={i === 0 ? reading : undefined}
          table={i === last ? table : undefined}
          reactions={currentReactions} onReact={onReact}
          pieces={(rest) => piecesOf(rest, m.text, i === 0 ? own : NO_CARDS, cards, live, bubbles.slice(0, i).join('\n'))} />
      ))}
      {!live && <ReactionBar reactions={currentReactions} onToggle={onReact && ((emoji) => onReact(emoji))} showCount={many} />}
    </>
  );
}

/** 말풍선 하나 — 마지막 것의 곁에 시각이 서고, 다가가면 그 위에 복사 손잡이가 뜬다. 인용하는 것은 이 말풍선의 글이다. */
function AnswerBubble({ text: words, whole, last, pieces, live, reading, table, at, many, reactions, onReact }: {
  text: string; /** 복사할 글 — 답 전체. */ whole: string; last: boolean; pieces: (text: string) => Piece[]; live: boolean; reading?: ReactNode; table?: ReactNode; at: number | undefined;
  /** 사람이 여럿인 대화의 답 — 복사는 메뉴로만 한다. */ many: boolean;
  reactions?: MessageReaction[]; onReact?: (emoji: string, add?: boolean) => void;
}) {
  const [copied, copy] = useCopy();
  const label = copied ? t('chat.copied') : t('chat.copy');
  const quoting = useQuoting(live ? '' : answerTextOf(words));
  const bubbleReactions: BubbleReactions | undefined = !live && onReact ? {
    mine: new Set((reactions ?? []).filter((r) => r.mine).map((r) => r.emoji)),
    onPick: (emoji) => onReact(emoji, true),
  } : undefined;
  const menu = useBubbleMenu(whole, live ? undefined : quoting, undefined, bubbleReactions);
  const { text, links } = useConsentSplit(words, !live);
  const parts = pieces(text);
  // 글도 카드도 표도 없으면 말풍선이 없다 — 표만 낸 답은 데이터 상자만 선다.
  const said = parts.some((p) => p.kind === 'card' || p.text !== '') || Boolean(reading) || Boolean(table) || (live && many);
  const time = at === undefined ? undefined : <SaidAt at={at} />;
  return (
    <>
      {said && (
        <div className="said-line">
          <div className={cx('message-agent-content bubble-touch', many && 'cv-said-text')} {...menu.bubble}>
            {reading}
            {parts.map((piece, i) => piece.kind === 'card'
              ? <DataResponseCard key={`card-${piece.card.id}`} data={piece.card} />
              : <AnswerText key={`text-${i}`} text={piece.text} settled={!live} connect />)}
            {table}
          </div>
          {!live && (
            <div className="said-side">
              {last && !many && whole !== '' && (
                <button type="button" className={cx('action-btn action-btn-copy', copied && 'is-copied')} title={label} aria-label={label}
                  onClick={() => copy(whole)}>
                  <Icon name={copied ? 'check' : 'copy'} />
                  <span className="action-btn__label">{label}</span>
                </button>
              )}
              {(many || links.length === 0) && time}
            </div>
          )}
        </div>
      )}
      <ConnectCards links={links} side={many && said ? undefined : time} bubble={said ? undefined : menu.bubble} />
      {menu.menu}
    </>
  );
}

/** 사람을 부르며 선 말 — 에이전트의 말이거나 시켜 둔 일의 실패다. 다른 대화에서 온 말이면 위에 무슨 일의 소식인지 서고, 누르면 그 대화로 간다. */
function CalledFor({ notice: n, children }: { notice: NoticeEntry; children: ReactNode }) {
  // 그 대화는 이 말보다 먼저 지워질 수 있다(끝난 일의 대화를 치우는 트리거) — 없는 대화를 열면 화면이 끝없이 다시 붙으려 한다.
  function follow(e: MouseEvent, id: string) {
    if (e.button !== 0 || e.metaKey || e.ctrlKey || e.shiftKey || e.altKey) return;
    e.preventDefault();
    getSession(id).then(
      () => navigate(sessionPath(id)),
      (error: unknown) => {
        if (error instanceof ApiError && error.status === 404) showAlert(t('session.message.fromGone'), 'info');
        else navigate(sessionPath(id));
      },
    );
  }
  const from = n.sessionId;
  return (
    <div data-testid="agent-said">
      {from !== undefined && (
        <a className="said-by said-by--from" href={sessionPath(from)} onClick={(e) => follow(e, from)}>
          {t('session.message.from', { name: (n.source ?? '').trim() || t('session.untitled') })}
        </a>
      )}
      {children}
    </div>
  );
}

/** 사람이 여럿인 대화의 답. */
function SaidAnswer({ author, members, message: m, live, own, cards, reading, table, boxes }: {
  author?: Author; members: Member[]; message: AgentMessageEntry; live: boolean; own: DataResponseEntry[]; cards: CardBook['byId'];
  reading?: ReactNode; table?: ReactNode; boxes?: ReactNode;
}) {
  return (
    <SaidBy author={author} members={members}>
      <AnswerBubbles message={m} live={live} own={own} cards={cards} reading={reading} table={table} at={m.at} many />
      {boxes}
    </SaidBy>
  );
}

/** 사람이 여럿인 대화에서 남이 한 말 — 회색 말풍선. */
function Said({ author, members, at, files, text = '', children }: {
  author?: Author; members: Member[]; at?: number; files?: ReactNode; /** 복사하고 인용할 글. */ text?: string; children: ReactNode;
}) {
  const menu = useBubbleMenu(text, useQuoting(text));
  return (
    <SaidBy author={author} members={members}>
      {files}
      <div className="said-line">
        {children && <div className="message-agent-content cv-said-text bubble-touch" {...menu.bubble}>{children}</div>}
        <div className="said-side"><SaidAt at={at} /></div>
      </div>
      {menu.menu}
    </SaidBy>
  );
}

/** 말한 이의 얼굴과 이름 — 에이전트는 이름 옆에 표시가 붙는다. */
/** The name of who talked with the voice; undefined when it is the one who looks. */
function talkerOf({ author }: VoiceTalkEntry, me: string | undefined, members: Member[]): string | undefined {
  if (author !== undefined && author.id === me) return undefined;
  return author?.name ?? members.find((m) => m.id === author?.id)?.name ?? t('session.author.unknown');
}

function SaidBy({ author, members, children }: { author?: Author; members: Member[]; children: ReactNode }) {
  const known = author ? members.find((m) => m.id === author.id) : undefined;
  const name = author ? (author.name ?? known?.name ?? t('session.author.unknown')) : t('session.author.unknown');
  return (
    <div className="cv-said">
      <Avatar id={author?.id ?? 'unknown'} name={name} kind={author?.kind} />
      <div className="cv-said-body">
        <div className="cv-said-meta">
          <b className="cv-author" data-testid="author">{name}</b>
          {author?.kind === 'agent' && <Pill tone="blue" rounded>{t('session.author.agent')}</Pill>}
        </div>
        {children}
      </div>
    </div>
  );
}

const TASK_STATE_TEXT = {
  run: 'task.state.run',
  ok: 'task.state.ok',
  fail: 'task.state.fail',
  stopped: 'task.state.stopped',
} as const;
const TASK_STATE_TONE: Record<keyof typeof TASK_STATE_TEXT, StatusTone> = {
  run: 'warning',
  ok: 'success',
  fail: 'error',
  stopped: 'neutral',
};

/** 서브에이전트 하나(또는 부른 호출을 모르는 백그라운드 작업) — 접어 두고 줄 하나로 상태를 보인다. 자식의 도구 호출은 펼쳐야 보인다. */
function TaskCard({ task, count, children }: { task: TaskEntry; count: number; children: ReactNode }) {
  return (
    // <details> 라 Card 부품(div)을 쓰지 못한다 — 같은 틀을 클래스로 단다.
    <details className="card cv-task" data-state={task.state} data-testid={`task-${task.id}`}>
      <summary>
        <strong>{t(task.kind === 'background' ? 'task.background' : 'task.label')}</strong> {task.title}
        <StatusBadge tone={TASK_STATE_TONE[task.state] ?? 'warning'}>{t(TASK_STATE_TEXT[task.state] ?? 'task.state.run')}</StatusBadge>
        {task.state === 'run' && task.lastTool && <span className="cv-task-last">{t('task.lastTool', { tool: task.lastTool })}</span>}
        {task.kind !== 'background' && <span className="cv-task-count">{t('task.calls', { count })}</span>}
      </summary>
      <ol className="cv-task-items tool-list">{children}</ol>
    </details>
  );
}

/** 대화 제목 — 없으면 "제목 없는 대화". 눌러 고치고 Enter 로 저장, Esc 로 그만둔다. */
function SessionTitle({ title, known, onRename }: { title: string | undefined; known: boolean; onRename: (title: string) => Promise<boolean> }) {
  const [draft, setDraft] = useState<string | null>(null);

  async function save() {
    const next = (draft ?? '').trim();
    if (next === '' || next === title) {
      setDraft(null);
      return;
    }
    if (await onRename(next)) setDraft(null);
  }

  if (draft !== null) {
    return (
      <input
        className="form__input cv-title-input"
        aria-label={t('session.title.label')}
        value={draft}
        maxLength={60}
        autoFocus
        onChange={(e) => setDraft(e.target.value)}
        onBlur={save}
        onKeyDown={(e) => {
          if (e.key === 'Enter') {
            e.preventDefault();
            void save();
          }
          if (e.key === 'Escape') setDraft(null);
        }}
      />
    );
  }
  if (title === undefined && !known) return null;
  return (
    <>
      <h2 className="cv-title" title={title}>{title ?? t('session.untitled')}</h2>
      <Button variant="ghost" size="sm" square data-testid="rename-session" onClick={() => setDraft(title ?? '')}
        aria-label={t('session.title.rename')} data-tooltip={t('session.title.rename')}><Icon name="edit" /></Button>
    </>
  );
}
