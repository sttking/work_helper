// Purpose: refactor-safety — 다른 탭에 가 있는 사람에게 답·되물음의 도착을 탭 제목이 알리고, 돌아오면 원래 제목으로 돌린다.
// web_quvi tab-title 시험을 옮겼다.
import { expect, test } from 'vitest';
import { watchTabTitle, type ArrivalKind } from './tabTitle';

function env(away: { hidden: boolean; focus: boolean }) {
  const handlers: Record<string, () => void> = {};
  const doc = {
    title: '대화 · QUVI',
    get hidden() {
      return away.hidden;
    },
    hasFocus: () => away.focus,
    addEventListener: (type: string, fn: () => void) => void (handlers[type] = fn),
    removeEventListener: () => undefined,
  };
  // 깜박임 시계 — 시험이 직접 한 박자씩 돌린다.
  const ticks: Array<() => void> = [];
  const win = {
    addEventListener: (type: string, fn: () => void) => void (handlers[type] = fn),
    removeEventListener: () => undefined,
    setInterval: (fn: () => void) => ticks.push(fn),
    clearInterval: () => { ticks.length = 0; },
  };
  const t = (kind: ArrivalKind, title: string) => `[${kind}] ${title}`;
  const watch = watchTabTitle({ window: win as never, document: doc as never, t });
  return { doc, handlers, ticks, tick: () => ticks[0]?.(), arrived: watch.arrived };
}

test('다른 탭에 있을 때 답이 오면 제목 앞에 표시하고, 돌아오면 원래 제목으로 돌린다', () => {
  const away = { hidden: true, focus: false };
  const e = env(away);
  e.arrived('answer');
  expect(e.doc.title).toBe('[answer] 대화 · QUVI');
  away.hidden = false;
  away.focus = true;
  e.handlers.visibilitychange();
  expect(e.doc.title).toBe('대화 · QUVI');
});

test('보고 있는 탭이면 제목을 건드리지 않는다', () => {
  const e = env({ hidden: false, focus: true });
  e.arrived('answer');
  expect(e.doc.title).toBe('대화 · QUVI');
});

test('보이지만 포커스가 없는 창(다른 모니터)도 떠난 것으로 보고, 포커스가 오면 되돌린다', () => {
  const away = { hidden: false, focus: false };
  const e = env(away);
  e.arrived('waiting');
  expect(e.doc.title).toBe('[waiting] 대화 · QUVI');
  away.focus = true;
  e.handlers.focus();
  expect(e.doc.title).toBe('대화 · QUVI');
});

test('떠나 있는 동안 여러 번 와도 표시는 마지막 하나만 원래 제목 앞에 선다', () => {
  const e = env({ hidden: true, focus: false });
  e.arrived('answer');
  e.arrived('waiting');
  expect(e.doc.title).toBe('[waiting] 대화 · QUVI');
});

test('도착하면 돌아올 때까지 표시와 원래 제목을 번갈아 보이고, 돌아오면 멈춘다', () => {
  const away = { hidden: true, focus: false };
  const e = env(away);
  e.arrived('answer');
  expect(e.doc.title).toBe('[answer] 대화 · QUVI');
  e.tick();
  expect(e.doc.title).toBe('대화 · QUVI');
  e.tick();
  expect(e.doc.title).toBe('[answer] 대화 · QUVI');
  away.hidden = false;
  away.focus = true;
  e.handlers.focus();
  expect(e.doc.title).toBe('대화 · QUVI');
  expect(e.ticks).toHaveLength(0);
});

test('여러 번 도착해도 시계는 하나이고, 깜박이는 사이 화면이 바꾼 제목이 새 원래 제목이다', () => {
  const e = env({ hidden: true, focus: false });
  e.arrived('answer');
  e.arrived('waiting');
  expect(e.ticks).toHaveLength(1);
  e.doc.title = '다른 대화 · QUVI';
  e.tick();
  expect(e.doc.title).toBe('[waiting] 다른 대화 · QUVI');
  e.tick();
  expect(e.doc.title).toBe('다른 대화 · QUVI');
});

test('보고 있는 탭에서는 깜박이지 않는다', () => {
  const e = env({ hidden: false, focus: true });
  e.arrived('answer');
  expect(e.ticks).toHaveLength(0);
});
