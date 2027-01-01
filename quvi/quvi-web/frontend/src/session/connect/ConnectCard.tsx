import { useEffect, useMemo, useState, type HTMLAttributes, type ReactNode } from 'react';
import { ButtonLink } from '../../components/Button';
import { cx } from '../../components/cx';
import { t } from '../../i18n';
import { dayOf, formatClock, formatDateTime, useTimePrefs } from '../../time';
import { useMarkdownReady } from '../answer/AnswerText';
import { awaitConnection, connectedSince, useConnections, type Connections } from './connections';
import { splitAnswer, splitNotice, type ConsentLink, type ConsentSplit } from './consent';
import './connect.css';

/**
 * `unread` 연결을 읽지 못했다 — 연결됐다고도 아니라고도 하지 않고 링크만 준다. `other` 보는 사람의 링크가 아니거나 빠진 서버다.
 * `again` 연결돼 있는데 다시 연결할 링크를 받았다(다른 계정으로).
 */
export type ConnectState = 'reading' | 'need' | 'unread' | 'again' | 'connected' | 'late' | 'other';

export function connectState(link: ConsentLink, known: Connections, now: number): { state: ConnectState; name: string; at?: number } {
  const late = now > link.expiresAt;
  if (!known.asked) return { state: 'reading', name: link.server };
  if (known.items === undefined) return { state: late ? 'late' : 'unread', name: link.server };
  const mine = known.items.find((c) => c.ref === link.ref);
  if (mine === undefined) return { state: 'other', name: link.server };
  const name = mine.serverName;
  const since = connectedSince(mine, link.issuedAt);
  if (since !== null) return { state: 'connected', name, at: since };
  if (!mine.connected) return { state: late ? 'late' : 'need', name };
  return late ? { state: 'connected', name, at: Date.parse(mine.connectedAt ?? '') || undefined } : { state: 'again', name };
}

const SAYS = {
  reading: 'connect.reading',
  need: 'connect.need',
  unread: 'connect.need',
  again: 'connect.again',
  connected: 'connect.connected',
  late: 'connect.late',
  other: 'connect.other',
} as const;

/** MCP 서버 하나의 계정 연결 — 누르면 동의 페이지가 새 창으로 열리고, 마치면 단추 자리에 연결된 때가 선다. */
export function ConnectCard({ link }: { link: ConsentLink }) {
  const known = useConnections();
  const prefs = useTimePrefs();
  const [, redraw] = useState(0);
  const now = Date.now() + known.ahead;
  const left = link.expiresAt - now;
  useEffect(() => {
    if (left < 0) return;
    const timer = setTimeout(() => redraw((n) => n + 1), left + 1000);
    return () => clearTimeout(timer);
  }, [link.expiresAt, known.ahead]);

  const { state, name, at } = connectState(link, known, now);
  const opens = state === 'need' || state === 'unread' || state === 'again';
  return (
    <section className="cv-confirm cv-connect" aria-label={t('connect.title', { name })} data-state={state} data-testid="connect-card">
      <div className="cv-connect__words" role="status">
        <b className="cv-connect__title">{t('connect.title', { name })}</b>
        <p>{t(SAYS[state], { name })}</p>
        {state === 'connected' && (
          <p className="cv-connect__at">
            {at === undefined ? t('connect.done')
              : t('connect.doneAt', { time: dayOf(at, prefs) === dayOf(now, prefs) ? formatClock(at, prefs) : formatDateTime(at, prefs) })}
          </p>
        )}
      </div>
      {opens && (
        <div className="cv-confirm-acts">
          <ButtonLink variant="primary" size="lg" href={link.href} target="_blank" rel="noopener noreferrer" data-testid="connect-open"
            onClick={() => awaitConnection(link.ref, link.issuedAt, link.expiresAt)}
            onAuxClick={() => awaitConnection(link.ref, link.issuedAt, link.expiresAt)}>
            {t('connect.open')}
          </ButtonLink>
        </div>
      )}
    </section>
  );
}

/**
 * 서버마다 카드 하나.
 *
 * @param side 마지막 카드 곁에 선다(말풍선 곁의 시각)
 * @param bubble 카드뿐인 말의 메뉴 — 말풍선이 없어 카드가 대신 받는다
 */
export function ConnectCards({ links, side, bubble }: {
  links: ConsentLink[]; side?: ReactNode; bubble?: HTMLAttributes<HTMLElement>;
}) {
  if (links.length === 0) return null;
  return (
    <div className={cx('cv-connects', bubble && 'bubble-touch')} {...bubble}>
      {links.map((link) => <ConnectCard key={link.ref} link={link} />)}
      {side !== undefined && <div className="said-side">{side}</div>}
    </div>
  );
}

const NONE: ConsentLink[] = [];

/** 끝난 답에서 카드로 설 링크와 남은 글 — 흐르는 답(`settled` false)은 주소가 다 오지 않았을 수 있어 글 그대로다. */
export function useConsentSplit(text: string, settled = true): ConsentSplit {
  const ready = useMarkdownReady();
  return useMemo(() => (settled ? splitAnswer(text) : { text, links: NONE }), [text, settled, ready]);
}

/** 답이 아닌 줄(경고)의 연결 안내 — 남은 글이 있을 때만 `children` 이 그 글을 그린다. */
export function WithConnectCards({ text, children }: { text: string; children: (rest: string) => ReactNode }) {
  const split = useMemo(() => splitNotice(text), [text]);
  if (split.links.length === 0) return children(text);
  return <div>{split.text !== '' && children(split.text)}<ConnectCards links={split.links} /></div>;
}
