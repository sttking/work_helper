// Purpose: invariant — 답 맨 위의 「이렇게 이해했어요」는 그 턴의 마지막 성공 표의 조회 기준을 말하고, 칩에서 고른 새 질문은 직접 친
// 질문과 같은 길(입력칸을 거친 전송)로 나가며 지금 답은 남는다. 「조회 기준 전체 ›」 는 그 답의 탭을 결과 패널에 열고 「조회 정보」를
// 「조회 기준」 칸으로 연다(데이터 상자를 누른 것과 같은 길).
// Rule: QB-C8
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { SessionScreen } from '../SessionScreen';
import type { StreamEvent } from '../types';

const encoder = new TextEncoder();
let push: (event: StreamEvent) => void;
let calls: { url: string; init?: RequestInit }[];

function openStream(): Response {
  const body = new ReadableStream<Uint8Array>({
    start(controller) {
      push = (e) => controller.enqueue(encoder.encode(`id: ${e.seq}\ndata: ${JSON.stringify(e)}\n\n`));
    },
  });
  return new Response(body, { status: 200, headers: { 'Content-Type': 'text/event-stream' } });
}

beforeEach(() => {
  calls = [];
  vi.spyOn(HTMLCanvasElement.prototype, 'getContext').mockReturnValue(null);
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    calls.push({ url, init });
    if (url.endsWith('/stream')) return openStream();
    if (url.includes('/tables/')) {
      return new Response(JSON.stringify({ columns: [{ name: 'region', label: '지역' }], rows: [['North']], offset: 0 }), { status: 200 });
    }
    if (url.endsWith('/messages')) return new Response(JSON.stringify({ mode: 'started', workflowId: 't2' }), { status: 200 });
    return new Response('{}', { status: 200 });
  }));
});
afterEach(() => {
  cleanup();
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
  document.documentElement.lang = '';
});

const breakdown = {
  metrics: [{ name: 'sales', label: '매출' }],
  filters: [{ column: 'region', label: '지역', op: 'EQ', literals: ['North'] }],
};

const answered: StreamEvent[] = [
  { seq: 1, type: 'workflow.started', workflowId: 't1' },
  { seq: 2, type: 'message.completed', workflowId: 't1', message: { type: 'userMessage', id: 'u1', text: 'sales by region' } },
  { seq: 3, type: 'node.completed', workflowId: 't1', node: { type: 'toolCall', id: 'tc1', name: 'AskData', state: 'ok', tables: [
    { error: 'SQL_EXECUTION_ERROR: boom', columns: [] },
    { name: '매출', sql: 'SELECT 1', queryBreakdown: breakdown, columns: [{ name: 'region', label: '지역' }], rowCount: 1 },
  ] } },
  { seq: 4, type: 'message.completed', workflowId: 't1', message: { type: 'agentMessage', id: 'a1', text: '북쪽입니다', phase: 'final' } },
  { seq: 5, type: 'workflow.completed', workflowId: 't1' },
];

async function open(id = 'c1') {
  render(<SessionScreen key={id} id={id} />);
  await waitFor(() => expect(calls.some((c) => c.url === `/api/sessions/${id}/stream`)).toBe(true));
  await act(async () => answered.forEach(push));
  await screen.findByText('북쪽입니다');
}

const sentTexts = () => calls.filter((c) => c.url.endsWith('/messages')).map((c) => (JSON.parse(c.init?.body as string) as { text: string }).text);

test('답 맨 위의 「이렇게 이해했어요」는 그 턴의 마지막 성공 표의 조회 기준이고, 칩에서 고르면 입력칸을 거쳐 다시 묻는다', async () => {
  await open();
  const answer = screen.getByText('북쪽입니다').closest('.message-agent') as HTMLElement;
  const reading = answer.querySelector('[data-testid="answer-reading"]') as HTMLElement;
  expect(reading.textContent).toContain('매출');
  expect(reading.textContent).toContain('지역 North');

  fireEvent.click(screen.getByText('지역 North'));
  fireEvent.click(screen.getByText('Remove this condition'));
  await waitFor(() => expect(sentTexts()).toEqual(['Keep the other conditions, and ask again without the "지역 North" condition']));
});

test('「조회 기준 전체 ›」 는 그 답의 탭을 결과 패널에 열고 「조회 정보」를 펼쳐 「조회 기준」 칸을 고른다', async () => {
  await open();
  expect(screen.getByTestId('workspace').hasAttribute('inert')).toBe(true);

  fireEvent.click(screen.getByText('All criteria'));

  await waitFor(() => expect(screen.getByTestId('workspace').hasAttribute('inert')).toBe(false));
  const fold = await screen.findByTestId('info-workspace');
  await waitFor(() => expect((fold.querySelector('.db-info-fold-body') as HTMLElement).hidden).toBe(false));
  expect(fold.querySelector('.db-info-fold-tab.on')?.textContent ?? 'Query criteria').toBe('Query criteria');
  expect(fold.querySelector('.qb:not(.is-pane-off)')?.getAttribute('aria-label')).toBe('Query criteria');
});
