import { useLayoutEffect, useState } from 'react';
import { Button } from '../../components/Button';
import { Icon } from '../../components/Icon';
import { t } from '../../i18n';

/** 입력 상자 맨 위의 인용 한 줄. 펼치면 보낼 인용의 전문이다. */
export function ComposerQuote({ text, onRemove, onFold }: { text: string; onRemove: () => void; /** 접거나 펼쳐 키가 바뀐 뒤. */ onFold: () => void }) {
  const [open, setOpen] = useState(false);
  useLayoutEffect(() => { onFold(); }, [open]);
  return (
    <div className="question-quote" data-open={open || undefined} data-testid="composer-quote">
      <b className="question-quote__label">{t('chat.quote.label')}</b>
      <span className="question-quote__text">{text}</span>
      <Button variant="ghost" size="xs" aria-expanded={open} onClick={() => setOpen((o) => !o)}>
        {t(open ? 'chat.quote.fold' : 'chat.quote.unfold')}
      </Button>
      <Button variant="icon" size="xs" square aria-label={t('chat.quote.remove')} data-tooltip={t('chat.quote.remove')}
        data-testid="composer-quote-remove" onClick={onRemove}>
        <Icon name="close" />
      </Button>
    </div>
  );
}
