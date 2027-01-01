import { useEffect, useRef } from 'react';
import { offerCanvas, type CanvasAction, type CanvasDid, type ScrollTo } from '../../screen/canvas';
import { largestScroller, scrollBox } from '../../screen/hands';
import { answerQuestion, readCanvas, readFile } from '../api';
import { fileTitle } from '../ResultFile';
import type { SessionState } from '../reducer';
import type { CanvasLookEntry, SessionCard } from '../types';
import { answerScreenLooks, followScreenLooks, leaveScreenLooks } from '../../screen/looks';
import { stateText, useTellScreen, type Screen } from '../../screen/situation';
import { unsaved } from '../document/unsaved';
import { SqlTabs } from '../workspace/db-sql-tabs';
import { Workspace } from '../workspace/workspace';
import { closeAsking, type CanvasState } from './CanvasPane';
import { isPageOf, tabLabels, toldNames, type CanvasTab } from './tabs';
import { canvasHost } from './canvas-iframe';
import { performLook, scrollPage, type LookEnv, type LookFailure } from './look';

/**
 * 도는 턴의 열린 `canvasLook` 을 이 화면이 해 보고 답한다 — 열린 질문에 답할 수 있는 사람(그 턴을 일으킨 사람에게만 온다)과 같다.
 * 한 id 에 한 번, 한 번에 하나씩.
 */
export function useCanvasLooks(sessionId: string, state: SessionState, canvas: CanvasState): void {
  const answered = useRef(new Set<string>());
  const queue = useRef<Promise<unknown>>(Promise.resolve());
  // 줄에 선 요청은 그때의 화면이 아니라 차례가 온 때의 Canvas 를 본다.
  const now = useRef(canvas);
  now.current = canvas;

  useEffect(() => {
    answered.current = new Set();
  }, [sessionId]);

  useEffect(() => {
    if (state.workflowId === null) return;
    for (const row of state.entries) {
      const look = row.entry as CanvasLookEntry;
      if (look.type !== 'canvasLook' || look.mode === 'app' || look.mode === 'screen' || look.state !== 'open' || row.workflowId !== state.workflowId) continue;
      if (answered.current.has(look.id)) continue;
      answered.current.add(look.id);
      const env: LookEnv = {
        tabs: () => {
          const front = frontOf(now.current);
          // 다른 대화의 카드에서 연 파일은 이 대화의 에이전트가 읽지 못한다.
          const own = ownTabs(now.current);
          const names = toldNames(own);
          return own.map((tab, i) => ({ name: names[i], shown: tab === front }));
        },
        isOpen: () => Workspace.isOpen(),
        arrived: (name) => until(() => toldNames(ownTabs(now.current)).includes(name)),
        change: (step, name) => changeCanvas(() => now.current, step, name),
        // 사람이 연 파일은 들여다볼 페이지가 아니다.
        openPage: () => {
          const front = frontOf(now.current);
          return front !== undefined && isPageOf(sessionId, front) ? front.name : null;
        },
        visibleFrame: () => (now.current.shown === null ? null : now.current.frames.current.get(now.current.shown.key) ?? null),
        readPage: (name) => readCanvas(sessionId, name),
        readBoard: async (name) => {
          const res = await readFile(sessionId, name);
          if (!res.ok) throw new Error(`HTTP ${res.status}`);
          return res.text();
        },
        sessionId,
      };
      queue.current = queue.current
        .then(() => performLook(look, env))
        .then((result) => answerQuestion(sessionId, look.id, JSON.stringify(result)))
        .catch(() => undefined);
    }
  }, [sessionId, state.entries, state.workflowId]);
}

// 화면이 상태를 옮겨 그리는 몫 — 그리는 중에 물으면 아직 옛 탭이다.
const DRAWN_MS = 2000;
const POLL_MS = 20;

async function until(done: () => boolean): Promise<void> {
  const end = Date.now() + DRAWN_MS;
  while (!done() && Date.now() < end) await new Promise((next) => { setTimeout(next, POLL_MS); });
}

/** 사람이 말로 시킨 것을 손으로 누른 것과 같은 길로 한다. 탭은 이 대화의 것만 다룬다. */
async function changeCanvas(canvas: () => CanvasState, step: Parameters<LookEnv['change']>[0], name: string | undefined): Promise<LookFailure | null> {
  if (step.action === 'close') {
    Workspace.close();
    return null;
  }
  if (step.action === 'open') return await openPanel(canvas) ? null : 'nothing-open';
  const own = ownTabs(canvas());
  const names = toldNames(own);
  const tab = name === undefined ? undefined : own[Math.max(names.indexOf(name), names.indexOf(`outputs/${name}`))];
  if (tab === undefined) return 'no-such-tab';
  if (step.action === 'show_tab') {
    await bringForward(canvas, tab);
    return null;
  }
  if (step.action !== 'close_tab') return 'could-not-look';
  if (step.discard !== true && (canvas().touched.current.has(tab.key) || unsaved.has(tab.key))) return 'unsaved';
  canvas().close(tab.key);
  await until(() => !canvas().tabs.some((t) => t.key === tab.key));
  return null;
}

/** 세울 것이 없으면 false. */
async function openPanel(canvas: () => CanvasState): Promise<boolean> {
  const { tabs, active } = canvas();
  if (!Workspace.isCanvasActive() || tabs.some((tab) => tab.key === active)) Workspace.open();
  else if (tabs.length > 0) canvas().select(tabs[tabs.length - 1].key);
  else if (SqlTabs.shownCells().length > 0) Workspace.selectSql();
  else return false;
  await until(() => !Workspace.isCanvasActive() || canvas().shown !== null);
  return true;
}

async function bringForward(canvas: () => CanvasState, tab: CanvasTab): Promise<void> {
  canvas().select(tab.key);
  await until(() => canvas().shown?.key === tab.key);
}

const plain = (name: string) => name.normalize('NFC').toLowerCase().replace(/\.[a-z0-9]{1,5}$/, '').replace(/[\s_-]+/g, '');

/** 보이스가 사람의 말로 한다. 사람의 손과 같아서 다른 대화의 파일 탭도 다루고, 잃을 것이 있으면 화면이 묻는다. 한 것은 바뀐 화면에서 읽어 말한다. */
async function canvasByWords(canvas: () => CanvasState, action: CanvasAction, words: string): Promise<CanvasDid> {
  const did = (outcome: CanvasDid['outcome']): CanvasDid => {
    const { tabs, active } = canvas();
    const names = tabLabels(tabs);
    const at = Workspace.isCanvasActive() ? tabs.findIndex((tab) => tab.key === active) : -1;
    const files = outcome === 'nothing-open' || outcome === 'none' || outcome === 'several' ? [...boxes().keys()] : [];
    return { outcome, open: Workspace.isOpen(), tabs: names, ...(at < 0 ? {} : { front: names[at] }), ...(files.length === 0 ? {} : { files }) };
  };
  if (action === 'close') {
    if (!Workspace.isOpen()) return did('there');
    Workspace.close();
    await until(() => canvas().shown === null);
    return did(Workspace.isOpen() || canvas().shown !== null ? 'stayed' : 'ok');
  }
  if (action === 'scroll') return did(await scrollShown(canvas(), words as ScrollTo));
  if (action === 'open' && words === '') {
    if (Workspace.isOpen()) return did('there');
    if (!await openPanel(canvas)) {
      const [only, ...others] = boxes().keys();
      return did(only !== undefined && others.length === 0 ? await openBox(canvas, only) : 'nothing-open');
    }
    return did(Workspace.isOpen() ? 'ok' : 'stayed');
  }
  const { tabs } = canvas();
  if (action === 'open' && callsBoth(tabs, words)) return did('several');
  const found = words === '' ? tabs.filter((tab) => tab === frontOf(canvas())) : called(tabs, words);
  // 이름의 일부만 맞는 탭보다 이름이 더 맞는 파일이 먼저다. 폴더만 다른 탭은 파일의 이름으로 견주어, 여럿이면 그대로 묻는다.
  const [labels, told] = [tabLabels(tabs), toldNames(tabs)];
  const tabFit = Math.min(NO_FIT, ...found.flatMap((tab) => [labels[tabs.indexOf(tab)], told[tabs.indexOf(tab)], fileTitle(tab.name)]).map((name) => fit(name, words)));
  if (action !== 'close_tab' && (found.length === 0 || (words !== '' && closest([...boxes().keys()], words).fit < tabFit))) return did(await openBox(canvas, words));
  if (tabs.length === 0) return did('nothing-open');
  if (found.length !== 1) return did(found.length === 0 ? 'none' : 'several');
  const [tab] = found;
  if (action !== 'close_tab') {
    if (canvas().shown?.key === tab.key) return did('there');
    await bringForward(canvas, tab);
    return did(canvas().shown?.key === tab.key ? 'ok' : 'stayed');
  }
  const asks = canvas().touched.current.has(tab.key);
  void closeAsking(canvas(), tab);
  if (asks) return did('asks');
  await until(() => !canvas().tabs.some((one) => one.key === tab.key));
  return did(canvas().tabs.some((one) => one.key === tab.key) ? 'stayed' : 'ok');
}

/** 보이는 탭을 굴린다. 페이지는 제 frame 안에서 구르므로 그 안의 script 에 시키고, 나머지는 콘솔이 그린 것이라 여기서 굴린다. */
async function scrollShown({ sessionId, shown, frames }: CanvasState, to: ScrollTo): Promise<CanvasDid['outcome']> {
  if (!Workspace.isOpen()) return 'closed';
  const frame = shown === null ? undefined : frames.current.get(shown.key);
  if (frame !== undefined) return scrollPage(frame, to);
  // 아직 그리는 중이거나 열지 못한 페이지다.
  if (shown !== null && isPageOf(sessionId, shown)) return 'stayed';
  const view = document.querySelector(shown === null ? '#dataView' : '.workspace-view.active');
  const box = view === null ? undefined : largestScroller([view]);
  return box !== undefined && scrollBox(box, to) ? 'ok' : 'at-end';
}

const MOST_BOXES = 20;

/** `shown`: 오른쪽 판이 지금 이것을 보인다. */
interface Box { el: HTMLElement; title: string; shown: (canvas: CanvasState) => boolean }

const BOXES = ['.result-box[data-looks]', '[data-opens]'].map((one) => `.chat-message-area ${one}`).join(',');

/**
 * 대화에 선 파일·보고서와 사람이 붙인 파일을 부르는 이름으로, 나중 것부터. 이름이 같으면 나중 것이다. 붙인 것과 답이 만든 것의 이름이 같으면
 * 서로 다른 파일이라 이름에 어느 쪽인지 붙인다.
 */
function boxes(): Map<string, Box> {
  const all: (Box & { sent: boolean })[] = [];
  for (const el of [...document.querySelectorAll<HTMLElement>(BOXES)].reverse()) {
    const { opens } = el.dataset;
    // 열 이름이 같은 표가 여럿일 수 있어, 데이터 상자는 질문까지 든 이름으로 부른다.
    const title = opens === undefined ? (el.dataset.called ?? el.querySelector('.result-box__title')?.textContent)?.trim() : fileTitle(opens);
    const sent = el.closest('.attachment-chip-list--sent') !== null;
    if (!title || all.length === MOST_BOXES || all.some((one) => one.title === title && one.sent === sent)) continue;
    all.push({ el, title, sent, shown: ({ shown, sessionId }) => Workspace.isOpen() && (opens === undefined ? el.getAttribute('aria-pressed') === 'true' : shown?.name === opens && shown.owner === sessionId) });
  }
  const twice = (title: string) => all.filter((one) => one.title === title).length > 1;
  return new Map(all.map((one) => [twice(one.title) ? `${one.title} (${one.sent ? 'attached by the person' : 'made in an answer'})` : one.title, one]));
}

/** 가장 잘 맞는 이름이 붙인 것과 만든 것 둘의 것이다 — 한쪽의 탭이 열려 있어도 어느 쪽인지 묻는다. */
function callsBoth(tabs: CanvasTab[], words: string): boolean {
  const all = boxes();
  if (words === '' || all.has(words)) return false;
  const best = Math.min(NO_FIT, ...[...tabLabels(tabs), ...[...all.values()].map(({ title }) => title)].map((name) => fit(name, words)));
  return best < NO_FIT && [...all].some(([name, { title }]) => name !== title && fit(title, words) === best);
}

const NO_FIT = 3;

/** 이름이 말과 얼마나 맞는가 — 0 그대로, 1 대소문자·띄어쓰기·확장자만 다르다, 2 일부다. */
function fit(name: string, words: string): number {
  if (name === words) return 0;
  const [has, wanted] = [plain(name), plain(words)];
  if (has === wanted) return 1;
  return wanted !== '' && has.includes(wanted) ? 2 : NO_FIT;
}

/** 가장 잘 맞는 이름들. */
function closest(names: string[], words: string): { found: string[]; fit: number } {
  const best = Math.min(NO_FIT, ...names.map((name) => fit(name, words)));
  return { found: best === NO_FIT ? [] : names.filter((name) => fit(name, words) === best), fit: best };
}

async function openBox(canvas: () => CanvasState, words: string): Promise<CanvasDid['outcome']> {
  const all = boxes();
  if (all.size === 0) return 'nothing-open';
  const { found } = closest([...all.keys()], words);
  if (found.length !== 1) return found.length === 0 ? 'none' : 'several';
  const shown = () => boxes().get(found[0])?.shown(canvas()) === true;
  if (shown()) return 'there';
  all.get(found[0])!.el.click();
  await until(shown);
  return shown() ? 'ok' : 'stayed';
}

function called(tabs: CanvasTab[], words: string): CanvasTab[] {
  const labels = tabLabels(tabs);
  const told = toldNames(tabs);
  const exact = tabs.filter((_, i) => labels[i] === words || told[i] === words);
  if (exact.length > 0) return exact;
  const wanted = plain(words);
  const same = tabs.filter((_, i) => plain(labels[i]) === wanted);
  return same.length > 0 || wanted === '' ? same : tabs.filter((_, i) => plain(labels[i]).includes(wanted));
}

/** 이 대화가 화면에 세워 둔 것 — 사람의 말과 함께 가고, 에이전트가 물으면 답한다. 다른 화면으로 옮겨도 도는 턴의 물음에는 이 페이지가 답한다. */
export function useConversationOnScreen(sessionId: string, state: SessionState, canvas: CanvasState, cards: SessionCard[], passedAnswers: () => Screen['passedAnswers']): void {
  useTellScreen(() => {
    const tabs = ownTabs(canvas);
    const names = toldNames(tabs);
    const front = frontOf(canvas);
    const frame = canvas.shown === null ? undefined : canvas.frames.current.get(canvas.shown.key);
    return {
      passedAnswers: passedAnswers(),
      cards: cards.filter(({ card }) => card.state === 'waiting' || card.state === 'open').map(({ about, card }) => (card.type === 'question'
        ? { kind: 'question', about: about ?? card.prompt } : { kind: 'confirmation', about: about ?? card.summary?.[0] ?? card.tool })),
      ...(tabs.length === 0 ? {} : { canvas: {
        open: Workspace.isOpen(), tabs: names,
        front: names[tabs.findIndex((tab) => tab === front)],
        state: Workspace.isOpen() && frame ? stateText(canvasHost(frame)?.modelContext) : undefined,
      } }),
    };
  });
  const now = useRef(canvas);
  now.current = canvas;
  useEffect(() => offerCanvas((action, tab) => canvasByWords(() => now.current, action, tab)), []);
  useEffect(() => { answerScreenLooks(sessionId, state); }, [sessionId, state]);
  const running = useRef(false);
  running.current = state.workflowId !== null;
  useEffect(() => {
    leaveScreenLooks(sessionId);
    return () => { if (running.current) followScreenLooks(sessionId); };
  }, [sessionId]);
}

const ownTabs = (canvas: CanvasState) => canvas.tabs.filter((tab) => tab.owner === canvas.sessionId);

/** 앞에 있는 탭 — 패널을 닫았으면 마지막에 보던 것이고, SQL 탭이 서 있으면 없다. */
function frontOf(canvas: CanvasState) {
  return Workspace.isCanvasActive() ? canvas.tabs.find((tab) => tab.key === canvas.active) : undefined;
}
