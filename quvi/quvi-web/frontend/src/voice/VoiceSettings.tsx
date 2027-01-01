import { useEffect, useRef, useState, type ReactNode } from 'react';
import { Button } from '../components/Button';
import { Icon } from '../components/Icon';
import { t } from '../i18n';
import { firstVoices, VOICES } from './voices';

/** One button for all a person may set of the voice. It opens over the app, and closes with Esc or a press anywhere else. */
export function VoiceSettings({ open, onOpen, voice, heard, onVoice, sound, children }: {
  open: boolean;
  onOpen: (open: boolean) => void;
  /** The name of the voice in use. */
  voice: string;
  /** The voice whose sample is heard now. */
  heard: string | null;
  onVoice: (name: string) => void;
  /** What is heard and with what; it stands first. */
  sound: ReactNode;
  children: ReactNode;
}) {
  const root = useRef<HTMLDivElement>(null);
  const [all, setAll] = useState(false);
  const close = useRef(onOpen);
  close.current = onOpen;
  useEffect(() => {
    if (!open) return;
    const away = (e: Event) => {
      if (e.target instanceof Node && root.current?.contains(e.target)) return;
      // Closing takes the picked voice up, which would move the button from under the press that ends the talk.
      if (e.target instanceof Element && e.target.closest('[data-voice-ends]')) return;
      close.current(false);
    };
    const esc = (e: KeyboardEvent) => { if (e.key === 'Escape') close.current(false); };
    document.addEventListener('pointerdown', away);
    document.addEventListener('keydown', esc);
    // A press inside the app's frame is not told of here, but takes the focus.
    window.addEventListener('blur', away);
    return () => {
      document.removeEventListener('pointerdown', away);
      document.removeEventListener('keydown', esc);
      window.removeEventListener('blur', away);
    };
  }, [open]);
  return (
    <div ref={root} className="voice-settings">
      <Button variant="ghost" size="sm" aria-haspopup="dialog" aria-expanded={open} data-testid="voice-settings" onClick={() => onOpen(!open)}>
        <Icon name="settings" />{t('voice.settings')}
      </Button>
      {open && (
        <div className="voice-settings__body" role="dialog" aria-label={t('voice.settings')}>
          {sound}
          <h3>{t('voice.which')}</h3>
          <div role="group" aria-label={t('voice.which')}>
            {(all ? VOICES : firstVoices(voice)).map((v) => (
              <button key={v.name} type="button" className="voice-settings__voice" aria-pressed={v.name === voice} data-testid={`voice-pick-${v.name}`}
                onClick={() => onVoice(v.name)}>
                <strong>{v.name}</strong>
                <span>{t(`voice.of.${v.of}`)} · {t(`voice.like.${v.like}`)}</span>
                {heard === v.name ? <Icon name="audioLines" label={t('voice.heardNow')} /> : v.name === voice && <Icon name="check" />}
              </button>
            ))}
          </div>
          <Button variant="ghost" size="sm" full data-testid="voice-all" onClick={() => setAll(!all)}>
            {all ? t('voice.fewer') : t('voice.all', { count: VOICES.length })}
          </Button>
          {children}
        </div>
      )}
    </div>
  );
}
