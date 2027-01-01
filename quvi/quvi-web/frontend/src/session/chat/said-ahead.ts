import type { UserMessageEntry } from '../types';
import type { Row } from '../reducer';
import { sameWords } from './personTags';

/**
 * 보냈지만 서버가 아직 대화의 줄로 돌려주지 않은 말 — 그동안 화면이 대신 세워 둔다. 새 대화가 넘긴 첫 질문도 이것이다. 도는 답에 보탠 말은
 * 여기 오지 않는다: 그것은 `steer-queue.ts` 의 대기 메시지다.
 */
export interface SaidAhead {
  key: string;
  text: string;
  files: { name: string; size?: number }[];
  /** 이 브라우저의 시계. */
  at: number;
  /** 보낼 때 이미 서 있던 줄들 — 같은 글을 전에도 보냈으면 그 줄은 이 말이 아니다. */
  before: ReadonlySet<string>;
  /** 지난 기록이 다 오기 전에 보냈다 — 서버가 답할 때까지는 글이 같아도 지난 줄일 수 있다. */
  early: boolean;
  /** 보내기에 서버가 답했다. */
  answered: boolean;
  /** 그 답이 말한 턴. */
  workflowId?: string;
}

/**
 * 아직 줄로 서지 않은 것들 — 줄 하나는 말 하나의 것이라, 같은 글을 두 번 보냈으면 줄도 둘이 와야 둘 다 내려간다.
 *
 * @param me 보는 사람의 id — 여럿인 대화에서 다른 사람이 한 같은 말은 이 말이 아니다
 */
export function stillAhead(said: SaidAhead[], entries: Row[], me?: string): SaidAhead[] {
  if (said.length === 0) return said;
  const taken = new Set<string>();
  return said.filter((s) => {
    const row = entries.find((r) => !taken.has(r.key) && isIt(s, r, me));
    if (row) taken.add(row.key);
    return row === undefined;
  });
}

function isIt(s: SaidAhead, row: Row, me: string | undefined): boolean {
  const m = row.entry as UserMessageEntry;
  if (m.type !== 'userMessage' || m.origin !== undefined || s.before.has(row.key)) return false;
  if (me !== undefined && m.author !== undefined && m.author.id !== me) return false;
  if (s.workflowId !== undefined && !m.joined && row.workflowId === s.workflowId) return true;
  return sameWords(s.text, m.text) && (!s.early || s.answered);
}
