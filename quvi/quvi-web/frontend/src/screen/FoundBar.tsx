import { useEffect } from 'react';
import { Icon } from '../components/Icon';
import { t } from '../i18n';
import { usePath } from '../shell/router';
import { endFind, step, useFound } from './find';
import './found-bar.css';

/** How many were found and on which one the screen stands; the same steps by hand. It comes only with a finding asked for in words. */
export function FoundBar() {
  const found = useFound();
  const path = usePath();
  useEffect(() => () => { void endFind(); }, [path]);
  if (!found) return null;
  const name = [found.kind && t(`screen.find.${found.kind}`), found.words].filter(Boolean).join(' · ');
  return (
    <div className="found-bar" role="group" aria-label={t('screen.find')} data-find="off" data-testid="found-bar"
      onKeyDown={(e) => {
        if (e.key !== 'Escape') return;
        e.stopPropagation();
        void endFind();
      }}>
      <span className="found-bar__words" title={name}>{name}</span>
      <span className="found-bar__count" role="status">{t('screen.find.count', { at: found.at, count: `${found.count}${found.more ? '+' : ''}` })}</span>
      <button type="button" onClick={() => void step(-1)} title={t('screen.find.previous')} aria-label={t('screen.find.previous')}><Icon name="arrowUp" size="sm" /></button>
      <button type="button" onClick={() => void step(1)} title={t('screen.find.next')} aria-label={t('screen.find.next')}><Icon name="arrowDown" size="sm" /></button>
      <button type="button" onClick={() => void endFind()} title={t('screen.find.end')} aria-label={t('screen.find.end')}><Icon name="close" size="sm" /></button>
    </div>
  );
}
