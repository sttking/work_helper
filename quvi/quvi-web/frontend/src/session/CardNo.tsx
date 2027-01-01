import { t } from '../i18n';
import type { ConfirmationEntry, QuestionEntry } from './types';

/** 카드의 번호 — 카드가 여러 장일 때 말로 어느 것인지 짚는 이름. 번호가 없는 옛 카드에는 서지 않는다. */
export function CardNo({ card }: { card: QuestionEntry | ConfirmationEntry }) {
  return card.no ? <span className="card-no">{t('waiting.no', { no: card.no })}</span> : null;
}
