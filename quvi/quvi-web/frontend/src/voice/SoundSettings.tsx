import { useEffect, useId, useRef, useState } from 'react';
import { Button } from '../components/Button';
import { t } from '../i18n';
import { canPickSpeaker, chooseSound, listDevices, useSoundChoice, useSoundInUse, type Device } from './devices';
import { loudness } from './orb';

/** Which microphone and speaker the voice uses on this computer, and how loud it is. All of it holds at once, also while somebody speaks. */
export function SoundSettings({ hears, onTry }: {
  /** How loud what the microphone hears is now. */
  hears: () => number;
  /** Plays a short sound as the voice would be heard. */
  onTry: () => void;
}) {
  const choice = useSoundChoice();
  const { mic, lost } = useSoundInUse();
  const [devices, setDevices] = useState<{ mics: Device[]; speakers: Device[] }>({ mics: [], speakers: [] });
  const id = useId();
  useEffect(() => {
    let isOpen = true;
    const read = () => { listDevices().then((found) => { if (isOpen) setDevices(found); }, () => undefined); };
    read();
    navigator.mediaDevices?.addEventListener?.('devicechange', read);
    return () => {
      isOpen = false;
      navigator.mediaDevices?.removeEventListener?.('devicechange', read);
    };
  }, []);
  const picksSpeaker = canPickSpeaker() && devices.speakers.length > 0;
  return (
    <>
      <h3><label htmlFor={`${id}-volume`}>{t('voice.volume')}</label></h3>
      <div className="voice-sound__row">
        <input id={`${id}-volume`} className="voice-sound__volume" type="range" min={0} max={100} step={5} value={choice.volume} data-testid="voice-volume"
          aria-valuetext={`${choice.volume}%`} onChange={(e) => chooseSound({ volume: Number(e.target.value) })} />
        <span className="voice-sound__number" aria-hidden="true">{choice.volume}%</span>
      </div>
      <h3><label htmlFor={`${id}-speaker`}>{t('voice.speaker')}</label></h3>
      <div className="voice-sound__row">
        {picksSpeaker && <DevicePick id={`${id}-speaker`} testId="voice-speaker" devices={devices.speakers} value={choice.speaker} onPick={(speaker) => chooseSound({ speaker })} />}
        <Button variant="secondary" size="sm" data-testid="voice-try" onClick={onTry}>{t('voice.speaker.try')}</Button>
      </div>
      {!picksSpeaker && <p>{t('voice.speaker.byDevice')}</p>}
      {picksSpeaker && lost.speaker && <p>{t('voice.speaker.lost')}</p>}
      <h3><label htmlFor={`${id}-mic`}>{t('voice.mic')}</label></h3>
      <div className="voice-sound__row">
        <DevicePick id={`${id}-mic`} testId="voice-mic" devices={devices.mics} value={choice.mic} onPick={(picked) => chooseSound({ mic: picked })} />
        <Meter hears={hears} />
      </div>
      {mic && <p data-testid="voice-mic-used">{t('voice.mic.used', { name: mic })}</p>}
      {lost.mic && <p>{t('voice.mic.lost')}</p>}
    </>
  );
}

function DevicePick({ id, testId, devices, value, onPick }: { id: string; testId: string; devices: Device[]; value: string; onPick: (id: string) => void }) {
  const isThere = value === '' || devices.some((d) => d.id === value);
  return (
    <select id={id} className="form__input" data-testid={testId} value={value} onChange={(e) => onPick(e.target.value)}>
      <option value="">{t('voice.device.usual')}</option>
      {!isThere && <option value={value}>{t('voice.device.gone')}</option>}
      {devices.map((d, i) => <option key={d.id} value={d.id}>{d.name || t('voice.device.unnamed', { number: i + 1 })}</option>)}
    </select>
  );
}

/** Moves while the microphone hears something. */
function Meter({ hears }: { hears: () => number }) {
  const bar = useRef<HTMLSpanElement>(null);
  const read = useRef(hears);
  read.current = hears;
  useEffect(() => {
    let frame = 0;
    const draw = () => {
      if (bar.current) bar.current.style.transform = `scaleX(${loudness(read.current()).toFixed(3)})`;
      frame = requestAnimationFrame(draw);
    };
    draw();
    return () => cancelAnimationFrame(frame);
  }, []);
  return <span className="voice-sound__meter" role="img" aria-label={t('voice.mic.level')} data-testid="voice-meter"><span ref={bar} /></span>;
}
