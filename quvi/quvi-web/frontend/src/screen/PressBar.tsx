import { useEffect } from 'react';
import { Icon } from '../components/Icon';
import { t } from '../i18n';
import { usePath } from '../shell/router';
import { leavePress, press, useWantedPress } from './press';
import './found-bar.css';
import './press-bar.css';

/** The button for what the browser wants a press for. It goes when they press it, close it or go to another screen. */
export function PressBar() {
  const what = useWantedPress();
  const path = usePath();
  useEffect(() => leavePress, [path]);
  if (!what) return null;
  const name = t(`screen.press.${what}`);
  return (
    <div className="found-bar press-bar" role="group" aria-label={name} data-find="off" data-testid="press-bar"
      onKeyDown={(e) => {
        if (e.key !== 'Escape') return;
        e.stopPropagation();
        leavePress();
      }}>
      <button type="button" className="press-bar__do" onClick={press}><Icon name={what === 'window' ? 'openPane' : 'maximize'} size="sm" />{name}</button>
      <button type="button" onClick={leavePress} title={t('screen.press.leave')} aria-label={t('screen.press.leave')}><Icon name="close" size="sm" /></button>
    </div>
  );
}
