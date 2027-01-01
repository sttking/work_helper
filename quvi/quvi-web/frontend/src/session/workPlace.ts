import type { Row } from './reducer';
import type { SubSession, ToolCallEntry } from './types';

// 인자는 앞에서부터 잘려 온다 — JSON 으로 읽지 못해도 온전히 든 칸은 읽는다. 글 안의 따옴표는 `\"` 라 칸의 이름으로 읽히지 않는다.
export function argument(call: ToolCallEntry, name: string): string | undefined {
  const found = new RegExp(`[{,]"${name}":("(?:[^"\\\\]|\\\\.)*")`).exec(call.input ?? '');
  return found === null ? undefined : (JSON.parse(found[1]) as string).trim();
}

/** 다른 세션에 한 일의 호출. 거절된 호출은 한 일이 없다. */
export function editsSessions({ entry }: Row): ToolCallEntry | null {
  if (entry.type !== 'toolCall') return null;
  const call = entry as ToolCallEntry;
  return call.state !== 'fail' && /(^|__)EditSessions$/.test(call.name) ? call : null;
}

/** 일을 맡긴 호출인가 — 인자를 읽지 못한 것도 든다. */
function opensWork(row: Row): boolean {
  const call = editsSessions(row);
  return call !== null && (argument(call, 'operation') ?? 'open') === 'open';
}

/**
 * 맡긴 일의 카드가 어느 줄 아래에 서나 — 줄의 key 마다, 맡긴 차례대로.
 *
 * <p>카드는 맡긴 호출 아래, 처음 생긴 자리에 선다. 그 뒤에 답·말·다른 일 무엇이 오든 카드 아래에 이어지고 자리는 바뀌지 않는다. 서버는
 * 어느 턴이 열었는지만 말해 호출은 맡긴 일(`task`)로 찾는다. 인자가 잘려 못 찾으면 인자를 읽지 못한 첫 호출, 그것도 없으면 그 턴의 마지막
 * 줄이다.
 *
 * @param rows 화면에 서는 줄, 선 차례대로
 */
export function placeWorks(works: readonly SubSession[], rows: readonly Row[]): ReadonlyMap<string, SubSession[]> {
  const turns = new Map(works.map((work) => [work.openedByWorkflowId, { calls: [] as { at: number; task?: string }[], last: -1 }]));
  rows.forEach((row, at) => {
    const turn = turns.get(row.workflowId);
    if (turn === undefined) return;
    turn.last = at;
    if (opensWork(row)) turn.calls.push({ at, task: argument(row.entry as ToolCallEntry, 'task') });
  });
  const found = works.flatMap((work) => {
    const { calls, last } = turns.get(work.openedByWorkflowId)!;
    if (last < 0) return [];
    const call = calls.find(({ task }) => task !== undefined && task === work.task?.trim()) ?? calls.find(({ task }) => task === undefined);
    return [{ work, at: call?.at ?? last }];
  });
  // 목록은 최근에 움직인 것부터 온다 — 그 차례를 따르면 일이 움직일 때마다 카드가 자리를 바꾼다.
  found.sort((a, b) => a.at - b.at || (a.work.id < b.work.id ? -1 : 1));
  const placed = new Map<string, SubSession[]>();
  for (const { work, at } of found) placed.set(rows[at].key, [...(placed.get(rows[at].key) ?? []), work]);
  return placed;
}

/**
 * 카드가 서는 도구 묶음에 다음 호출을 잇지 않는가 — 이으면 카드 뒤에 한 일이 카드 위에 적힌다. 잇달아 맡긴 호출은 이어서 카드가 모여 선다.
 */
export const afterCards = (placed: ReadonlyMap<string, SubSession[]>) => (run: Row[], next: Row): boolean =>
  !opensWork(next) && run.some((row) => placed.has(row.key));
