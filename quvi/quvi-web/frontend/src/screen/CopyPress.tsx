import { useEffect, useSyncExternalStore } from 'react';
import { Icon } from '../components/Icon';
import { t } from '../i18n';
import { usePath } from '../shell/router';
import { leaveCopy, onWaitingCopy, pressCopy, waitingCopy } from './copies';
import './found-bar.css';

/** For a browser that copies on the person's own press alone. */
export function CopyPress() {
  const waiting = useSyncExternalStore(onWaitingCopy, waitingCopy);
  const path = usePath();
  useEffect(() => leaveCopy, [path]);
  if (!waiting) return null;
  return (
    <div className="found-bar copy-press" role="group" aria-label={t('screen.copy')} data-find="off" data-testid="copy-press"
      onKeyDown={(e) => {
        if (e.key !== 'Escape') return;
        e.stopPropagation();
        leaveCopy();
      }}>
      <button type="button" className="copy-press__do" onClick={() => void pressCopy()}><Icon name="copy" size="sm" />{t('screen.copy')}</button>
      <span className="found-bar__words" title={waiting.copied.line}>{waiting.copied.line}</span>
      <button type="button" onClick={leaveCopy} title={t('screen.copy.leave')} aria-label={t('screen.copy.leave')}><Icon name="close" size="sm" /></button>
    </div>
  );
}
