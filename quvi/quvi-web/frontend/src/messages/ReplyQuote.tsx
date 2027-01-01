import { t } from '../i18n';
import { Icon } from '../components/Icon';
import { cx } from '../components/cx';
import type { RoomQuote } from './api';

/** 원본의 첫 줄과 파일 수. */
export function quoteLine(quote: Pick<RoomQuote, 'text' | 'files'>): string {
  return [quote.text, quote.files === undefined ? undefined : t('rooms.last.files', { n: quote.files })].filter(Boolean).join(' · ');
}

/** 답장의 원본 — 누가 한 말인지와 첫 줄. 사라진 원본에는 글이 없다. `onOpen` 이 있으면 누를 때 원본으로 간다. `alone` 은 아래에 말이 없는 답장이다. */
export function ReplyQuote({ quote, alone, onOpen }: { quote: Omit<RoomQuote, 'id'>; alone?: boolean; onOpen?: () => void }) {
  const look = cx('message-quote', quote.gone ? 'message-quote--gone' : 'message-quote--of', alone && 'message-quote--alone');
  if (quote.gone) return <p className={look} data-testid="reply-quote"><Icon name="replyArrow" /><span className="message-quote__words">{t('rooms.reply.gone')}</span></p>;
  const words = (
    <>
      <Icon name="replyArrow" />
      <span className="message-quote__words">
        <b translate="no">{quote.authorName ?? t('session.author.unknown')}</b>
        <span>{quoteLine(quote)}</span>
      </span>
    </>
  );
  return onOpen === undefined ? <div className={look} data-testid="reply-quote">{words}</div> : (
    <button type="button" className={look} title={t('rooms.reply.open')} data-testid="reply-quote" onClick={onOpen}>{words}</button>
  );
}
