import { useEffect, useState } from 'react';
import { Button } from '../components/Button';
import { t } from '../i18n';
import { canCall, keysOf, NO_KEY } from './key';

/** The key that calls the voice, as the person presses the one they want (QAP-C26). */
export function VoiceKeyChoice({ value, onPick }: { value: string; /** null goes back to the deployment's own. */ onPick: (key: string | null) => void }) {
  const [taking, setTaking] = useState(false);
  useEffect(() => {
    if (!taking) return;
    const take = (e: KeyboardEvent) => {
      e.preventDefault();
      // Neither the key in use nor the settings' own Esc is to act on this press.
      e.stopImmediatePropagation();
      if (e.key === 'Escape') return setTaking(false);
      if (e.repeat || !canCall(keysOf(e))) return;
      setTaking(false);
      onPick(keysOf(e));
    };
    document.documentElement.dataset.takesKey = '';
    window.addEventListener('keydown', take, true);
    return () => {
      delete document.documentElement.dataset.takesKey;
      window.removeEventListener('keydown', take, true);
    };
  }, [taking, onPick]);
  return (
    <>
      <h3>{t('voice.key')}</h3>
      <div className="voice-settings__key">
        <Button size="sm" aria-pressed={taking} data-testid="voice-key" onClick={() => setTaking(!taking)}>
          {taking ? t('voice.key.press') : value === NO_KEY ? t('voice.key.none') : value}
        </Button>
        {value !== NO_KEY && <Button variant="ghost" size="sm" data-testid="voice-key-off" onClick={() => onPick(NO_KEY)}>{t('voice.key.off')}</Button>}
        <Button variant="ghost" size="sm" data-testid="voice-key-default" onClick={() => onPick(null)}>{t('voice.key.default')}</Button>
      </div>
      <p>{t('voice.key.also')}</p>
    </>
  );
}
