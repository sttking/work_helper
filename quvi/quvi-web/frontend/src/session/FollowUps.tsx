import { useCallback, useEffect, useLayoutEffect, useRef, useState } from 'react';
import { t } from '../i18n';
import { Icon } from '../components/Icon';
import type { Row } from './reducer';
import { SETTLING } from './settling';
import type { FollowUpsEntry } from './types';

// 좁은 채팅 패널에서 답변을 밀어내지 않는 만큼.
const MAX_ROWS = 3;

/**
 * 가장 최근 턴의 이어서 물을 문장 — 턴이 돌지 않을 때만, 그 뒤에 아무도 말하지 않았을 때만. 한 화면에 한 벌뿐이다: 새 질문을
 * 보내면 걷히고 옛 답변 아래에는 남지 않는다.
 */
export function latestFollowUps(entries: Row[], running: boolean, quiet: ReadonlySet<string> = new Set()): FollowUpsEntry | null {
  if (running) return null;
  let lastWorkflow: string | null = null;
  for (let i = entries.length - 1; i >= 0 && lastWorkflow === null; i--) {
    const { workflowId } = entries[i];
    if (workflowId !== '' && !quiet.has(workflowId)) lastWorkflow = workflowId;
  }
  if (lastWorkflow === null) return null;
  let found: FollowUpsEntry | null = null;
  for (const row of entries) {
    if (quiet.has(row.workflowId)) continue;
    if (row.entry.type === 'followUps' && row.workflowId === lastWorkflow) found = row.entry as FollowUpsEntry;
    else if (found !== null && row.entry.type === 'userMessage') found = null;
  }
  return found;
}

interface Props {
  entry: FollowUpsEntry;
  /** 다음 말이 섰다 — 옅어지며 자리를 내주고, 보내지 못한 것으로 끝나면 다시 선다. */
  leaving: boolean;
  /** 직접 친 질문과 같은 길로 보낸다. */
  onSend: (question: string) => void;
  /** 보내지 않고 입력칸에 옮긴다. */
  onEdit: (question: string) => void;
}

/**
 * 추천 질의 — web_quvi follow-ups.js 의 markup·class 그대로. 칩을 누르면 곧바로 보내고, 칩에 다가가면 뜨는 연필은 문장을 입력칸에
 * 옮기고 멈춘다. 구역의 이름은 화면 낭독기만 읽는다.
 *
 * 답이 끝나고 몇 초 뒤에 온다. 그동안 사람은 읽거나 쓰고 있으므로, 대화 끝의 늘 있는 여백 안에 서서 아무것도 밀지 않는다(messages.css).
 */
export function FollowUps({ entry, leaving, onSend, onEdit }: Props) {
  // 다음 말을 이미 보낸 뒤에 왔으면 서지 않는다 — 떴다가 곧바로 사라지는 것도 보이지 않는다.
  const [stood, setStood] = useState(!leaving);
  if (!leaving && !stood) setStood(true);
  // 빈자리에 막 뜬 칩은 잠깐 누름을 받지 않는다 — 다른 것을 누르려던 손이 질문을 보내 버린다.
  const [settled, setSettled] = useState(SETTLING.ms === 0);
  useEffect(() => {
    if (settled || !stood) return undefined;
    const timer = setTimeout(() => setSettled(true), SETTLING.ms);
    return () => clearTimeout(timer);
  }, [settled, stood]);
  const list = useRef<HTMLUListElement>(null);
  const [cut, setCut] = useState({ before: false, after: false });
  const measure = useCallback(() => {
    const el = list.current;
    if (!el) return;
    const before = el.scrollLeft > 1;
    const after = el.scrollWidth - el.clientWidth - el.scrollLeft > 1;
    setCut((was) => (was.before === before && was.after === after ? was : { before, after }));
  }, []);
  useLayoutEffect(() => {
    measure();
    if (typeof ResizeObserver === 'undefined' || list.current === null) return;
    const observer = new ResizeObserver(measure);
    observer.observe(list.current);
    return () => observer.disconnect();
  }, [measure, entry, stood]);
  const items = (entry.questions ?? []).map((q) => (q == null ? '' : String(q).trim())).filter(Boolean).slice(0, MAX_ROWS);
  if (items.length === 0 || !stood) return null;
  return (
    <section className="follow-ups" id="followUps" aria-label={t('followUps.title')} data-testid="follow-ups"
      data-leaving={leaving || undefined} inert={leaving}>
      <ul ref={list} className="follow-ups__list" data-before={cut.before || undefined} data-after={cut.after || undefined} onScroll={measure}>
        {items.map((q) => (
          <li key={q} className="follow-up">
            <button type="button" className="follow-up__send" title={t('followUps.send')}
              onClick={() => { if (settled) onSend(q); }}>
              <span className="follow-up__text">{q}</span>
            </button>
            <button type="button" className="follow-up__edit" title={t('followUps.editHint')} aria-label={t('followUps.edit')}
              onClick={() => { if (settled) onEdit(q); }}>
              <Icon name="edit" />
            </button>
          </li>
        ))}
      </ul>
    </section>
  );
}
