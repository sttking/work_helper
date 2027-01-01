// web_quvi chat-js/chat/db-applied-access.js 를 옮긴 것 — 이 SQL 에 실제로 들어간 Access Rule 을 Semantic Table 이름·규칙 종류·
// 운영자가 쓴 설명으로 보인다. 결과가 비었을 때 "권한 범위로 좁혀서 없는 것" 인지를 읽는 자리다. 설명은 운영자의 것이라 그대로 싣고,
// 종류 이름만 여기가 갖는다. 걸린 결과에는 늘 뜨고, 안 걸린 결과에는 칸이 없다.
import { t, type StringKey } from '../../i18n';
import type { AccessRule } from '../types';
import { Pane, Status, withDots } from './InfoPane';

const TYPE_KEYS: Record<string, StringKey> = {
  where: 'chat_db.access.type.where',
  column: 'chat_db.access.type.column',
  relation: 'chat_db.access.type.relation',
};

export function appliedRules(rules: AccessRule[] | null | undefined): AccessRule[] {
  return Array.isArray(rules) ? rules.filter((r) => r && r.type) : [];
}

/** 칸이 설 것이 없으면 null. */
export function AppliedAccessPane({ rules, off }: { rules: AccessRule[] | null | undefined; off?: boolean }) {
  const list = appliedRules(rules);
  if (!list.length) return null;
  return (
    <Pane className="qb ev" label={t('chat_page.data.appliedAccess')} title={t('chat_db.access.title')} summaryParts={summaryOf(list)} off={off}>
      <div className="qb-body ev-body">
        <p className="ev-lead">{t('chat_db.access.lead')}</p>
        <div className="ev-rows">
          {list.map((r, i) => [
            <Status key={`k${i}`} kind="used" label={typeLabel(r.type)} />,
            <span key={`m${i}`} className="ev-name">{r.table || '—'}</span>,
            <span key={`w${i}`} className="ev-why access-why" title={r.description || undefined}>
              {r.description || t('chat_db.access.noDescription')}
            </span>,
          ])}
        </div>
      </div>
    </Pane>
  );
}

function summaryOf(list: AccessRule[]) {
  // 종류별 개수 — 접힌 채로도 무엇이 걸렸는지가 읽힌다.
  const counts = new Map<string, number>();
  list.forEach((r) => counts.set(r.type, (counts.get(r.type) || 0) + 1));
  return withDots([...counts.entries()].map(([type, n]) => <span key={type} className="ev-funnel">{`${typeLabel(type)} ${n}`}</span>));
}

export function typeLabel(type: string): string {
  const key = TYPE_KEYS[String(type).toLowerCase()];
  return key ? t(key) : String(type);
}
