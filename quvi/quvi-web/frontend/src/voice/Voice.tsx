import { useCallback, useEffect, useRef, useState, useSyncExternalStore, type PointerEvent } from 'react';
import { Alert } from '../components/Alert';
import { Button, ButtonLink } from '../components/Button';
import { cx } from '../components/cx';
import { Icon } from '../components/Icon';
import { Segmented } from '../components/Segmented';
import { showAlert } from '../components/Toast';
import { MicDenied } from '../desktop/dictationMic';
import { onSpeaksElsewhere, speaksElsewhere } from '../desktop/dictateElsewhere';
import { useHoldsUnsent } from '../desktop/unsent';
import { t } from '../i18n';
import { getPersonalPrefs, setPersonalPrefs, usePersonalPrefs } from '../personal/prefs';
import { composerOffers } from '../session/api';
import { ESC_OWNERS } from '../session/chat/keybindings';
import { sessionPath } from '../session/SessionList';
import { useFramePart } from '../screen/frame';
import { givesOver, handedOver } from '../screen/overReload';
import { beforeReload } from '../screen/reload';
import { getSettings, saveSettings } from '../settings/api';
import { currentHome, useHome } from '../shell/home';
import { AppUpdate, isUpdate, UPDATE_TOOL } from './appUpdate';
import { openAgent } from './agent';
import { Errands, isErrand, NO_ERRANDS, takeSaid, textsOf, type Unfinished } from './errands';
import { Kept } from './kept';
import { forget, isElsewhere, Meeting, unfinished, type MeetingRecord, type MeetingState } from './meeting';
import { handOver, keepPicture } from './minutes';
import { flagged, knowNames, namesKnown } from './pcNames';
import { nativeVoice, NO_KEY, watchKey, type NativeShown } from './key';
import { openModel } from './model';
import { loudness, type OrbState } from './orb';
import { OwnChat } from './ownChat';
import { chooseSound, useSoundChoice } from './devices';
import { Addresses } from './addresses';
import { offerVoice, whyNoMic, type NotStarted, type VoiceAsk } from './asked';
import { answerApp, backAgain, briefFor, greetingOf, instructionsFor, reloaded, takenOver, type Page } from './page';
import { pcSource } from './pcSound';
import { canPicture } from './pictures';
import { useClear } from './clear';
import { placeAt, rememberedPlace, rememberPlace } from './place';
import { Press } from './press';
import { calledIn, isCall, isMeeting, MEETING_TOOLS, RECORD, runMeeting, type Recorder } from './recording';
import { Said, type Line } from './said';
import { Samples } from './samples';
import { SmallWindow } from './SmallWindow';
import { canOpenByItself, canOpenSmallWindow, closeSmallWindow, openByItself, openSmallWindow, setOpensByItself, useOpensByItself, useSmallWindow } from './pip';
import { SoundSettings } from './SoundSettings';
import { canSpeak, openSound } from './sound';
import { onPageShown, pageShown } from './stage';
import { Surface } from './surface';
import { NO_CAPTIONS, NO_HEARING, Talk, type TalkState, type Utterance } from './talk';
import { isTone, TONES, toneWords, type Tone } from './tones';
import { Orb, VoicePanel } from './VoicePanel';
import { VoiceKeyChoice } from './VoiceKeyChoice';
import { VoiceSettings } from './VoiceSettings';
import { VOICES } from './voices';
import type { WalkState } from './walk';
import { canTurnOnAgain, whyFailed, wordsOf } from './why';
import { formatClock } from '../time';
import { NO_TAKING_ON } from './waiting';
import { isWriting, settled, WRITE_TOOL, Writing } from './writing';

const CAPTIONS_OFF = 'quring.voice.captionsOff';
/** A pointer that moved this far drags the logo and presses nothing. */
const DRAG_PX = 6;
const LEVEL_MS = 80;
/** So many addresses of this talk go with a request that names none. */
const MAX_ADDRESSES = 10;
/** So loud again when it was silent since the page was opened. */
const UNSILENCED = 50;

/** The talk of the page before this one, which was loaded anew because the person asked it to. */
interface TalkBefore { isOn: boolean; isOpen: boolean; own: string | null; lines: readonly Line[]; work: Unfinished | null; names?: readonly string[] }

/** The person's default chat now, or null while they have none. */
function defaultChat(): string | null {
  const home = currentHome();
  return home.kind === 'chat' ? home.id : null;
}

function MicOff() {
  return (
    <svg viewBox="0 0 24 24" width="1em" height="1em" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
      <rect x="9" y="3" width="6" height="11" rx="3" /><path d="M5 11a7 7 0 0 0 14 0" /><path d="M12 18v3" /><path d="M4 3l16 18" />
    </svg>
  );
}

/**
 * The voice, on every screen of the console: one logo, always at the same place. It stands above the screens, so going from one to
 * another ends nothing. On is one thing, and the microphone open another: a closed one leaves what is being said and done alone.
 */
export function Voice() {
  const [offered, setOffered] = useState(false);
  const page = useSyncExternalStore(onPageShown, pageShown);
  const prefs = usePersonalPrefs();
  const [state, setShown] = useState<TalkState | 'off' | 'opening'>('off');
  /** Known at once, before it is drawn: two asks in one moment open one talk. */
  const stateNow = useRef(state);
  const setState = (next: typeof state) => {
    stateNow.current = next;
    setShown(next);
  };
  const [open, setOpen] = useState(true);
  const [walk, setWalk] = useState<{ state: WalkState; label: string | null }>({ state: 'off', label: null });
  const [captions, setCaptions] = useState(NO_CAPTIONS);
  const [hearing, setHearing] = useState(NO_HEARING);
  const [blocked, setBlocked] = useState(false);
  const [deaf, setDeaf] = useState(false);
  // Given back while it was closed long, the microphone is being opened again.
  const [taking, setTaking] = useState(false);
  // The next step was opened, and nothing is said of it yet.
  const [stepping, setStepping] = useState(false);
  // Nothing came for what the person said last.
  const [unanswered, setUnanswered] = useState(false);
  const [errands, setErrands] = useState(NO_ERRANDS);
  /** The conversation the voice handed work to. */
  const [handedTo, setHandedTo] = useState<string | null>(null);
  // Picked here; the account's own takes its place once it is kept.
  const [picked, setPicked] = useState<{ voiceName?: string; voiceTone?: Tone }>({});
  /** Of the app the talk was called on. It holds to the end of the talk: a voice that changed with every app would be another each time. */
  const byApp = useRef<Page['voice']>(undefined);
  const spokenWith = () => {
    const { name, tone } = byApp.current ?? {};
    const named = VOICES.some((v) => v.name === name) ? name : undefined;
    return {
      name: picked.voiceName ?? ((prefs.voiceChosen ? undefined : named) ?? prefs.voiceName),
      tone: picked.voiceTone ?? prefs.voiceTone ?? (isTone(tone) ? tone : 'plain'),
    };
  };
  const { name: voice, tone } = spokenWith();
  const wanted = useRef({ name: voice, tone });
  wanted.current = { name: voice, tone };
  const [settingsOpen, setSettingsOpen] = useState(false);
  const [heard, setHeard] = useState<string | null>(null);
  const [resting, setResting] = useState(false);
  const samples = useRef<Samples | null>(null);
  const { volume } = useSoundChoice();
  /** The last volume that could be heard, on this page. */
  const audible = useRef(volume);
  if (volume > 0) audible.current = volume;
  const [captionsShown, setCaptionsShown] = useState(() => localStorage.getItem(CAPTIONS_OFF) === null);
  const [place, setPlace] = useState(rememberedPlace);
  const root = useRef<HTMLDivElement>(null);
  /** Gives the talk to another model that speaks with the voice picked since. */
  const changeVoice = useRef<(() => void) | null>(null);
  const talk = useRef<Talk | null>(null);
  const surface = useRef<Surface | null>(null);
  const handedOn = useRef<Errands | null>(null);
  const gone = useRef(false);
  /** Ended by the person while there was no connection yet. */
  const endsOnceOpen = useRef(false);
  const endTalk = () => {
    if (talk.current) talk.current.close();
    else endsOnceOpen.current = true;
  };
  /** Of every talk since the page was opened. */
  const said = useRef<Said>(undefined as never);
  const [talkBefore] = useState(() => handedOver<TalkBefore>('voice', true));
  const own = useRef<OwnChat>(undefined as never);
  own.current ??= new OwnChat(talkBefore?.own);
  const conversationNow = async () => {
    // Asked again later: a conversation of its own is opened only for a person known to have no default chat.
    if (currentHome().kind === 'pending') throw new Error('the default chat is not known yet');
    return defaultChat() ?? own.current.open();
  };
  const kept = useRef<Kept>(undefined as never);
  kept.current ??= new Kept({ conversation: conversationNow, gone: (id) => own.current.left(id) });
  if (said.current === undefined) knowNames(talkBefore?.names ?? []);
  said.current ??= new Said((line) => kept.current.put(flagged(line)), talkBefore?.lines);
  const meeting = useRef<Meeting | null>(null);
  /** `ending`: nothing is heard any more, and the last words are being written down. */
  const [recording, setRecording] = useState<(MeetingState & { began: number; ending?: boolean; byButton?: boolean; /** The person is still to tell the others of it. */ untold?: boolean }) | null>(null);
  /** The microphone is being opened for a meeting: two asks in one moment begin one. */
  const beginning = useRef(false);
  const [isBeginning, setBeginning] = useState(false);
  /** One that a page which is gone left unfinished. */
  const [cutOff, setCutOff] = useState<MeetingRecord | null>(null);
  const dictates = useRef(false);
  const handing = useRef(false);
  /** What letting go ends. */
  const release = useRef<(() => void) | null>(null);
  // The desktop app does not restart into a new version while the person talks.
  useHoldsUnsent(state !== 'off', false, true);
  useHoldsUnsent(recording !== null);
  useEffect(() => {
    const lets = [
      beforeReload(() => Promise.allSettled([kept.current.save(), handedOn.current?.sending])),
      givesOver('voice', (asked): TalkBefore | undefined => (asked ? {
        isOn: talk.current !== null, isOpen: presenting.current ? getPersonalPrefs().voiceWhilePresenting === 'open' : wantsOpen.current,
        own: own.current.now, lines: said.current.all, work: handedOn.current?.handOver() ?? null, ...(namesKnown().length > 0 ? { names: namesKnown() } : {}),
      } : undefined)),
    ];
    return () => lets.forEach((end) => end());
  }, []);

  useEffect(() => {
    gone.current = false;
    if (canSpeak()) composerOffers().then((offers) => {
      if (gone.current) return;
      dictates.current = offers.dictationMaxSeconds > 0;
      setOffered(offers.voice === true);
    }, () => undefined);
    isElsewhere().then((elsewhere) => { if (!gone.current && !elsewhere && !meeting.current) setCutOff(unfinished()); }, () => undefined);
    return () => {
      gone.current = true;
      talk.current?.close();
      samples.current?.close();
      meeting.current?.leave();
      void kept.current.save(true);
    };
  }, []);
  useEffect(() => {
    // The last moment a phone or a closing page is sure to run anything.
    const leaving = () => { if (document.visibilityState === 'hidden') void kept.current.save(true); };
    document.addEventListener('visibilitychange', leaving);
    return () => document.removeEventListener('visibilitychange', leaving);
  }, []);

  useEffect(() => { surface.current?.show(page); }, [page]);
  const { takingOn, stillAfterMs, stillEveryMs } = prefs.voiceWaiting;
  useEffect(() => { handedOn.current?.waitsAnew(); }, [takingOn, stillAfterMs, stillEveryMs]);

  /** The microphone, as the person last left it outside a presentation. */
  const wantsOpen = useRef(true);
  const presenting = useRef(false);

  /** Why the voice neither hears nor speaks for now. */
  const quiet = useRef({ sample: false });
  const elsewhere = useSyncExternalStore(onSpeaksElsewhere, speaksElsewhere);

  const mustRest = () => quiet.current.sample || speaksElsewhere();
  const settleRest = () => talk.current?.rest(mustRest());
  useEffect(() => { settleRest(); }, [elsewhere]);

  function hear(on: boolean) {
    setOpen(on);
    talk.current?.hearOnlyHeld(!on);
  }

  // Closed while an app is gone through, unless the person wants to be able to speak into it at any time.
  function onWalk(now: { state: WalkState; label: string | null }) {
    if (gone.current) return;
    setWalk(now);
    const was = presenting.current;
    presenting.current = now.state === 'on';
    if (presenting.current === was) return;
    hear(presenting.current ? getPersonalPrefs().voiceWhilePresenting === 'open' : wantsOpen.current);
  }

  /** @param into the conversation its words go to; the default chat when nobody named one */
  async function record(from: MeetingRecord | string, { into, heard = [], byButton }: { into?: string; heard?: Utterance[]; byButton?: boolean } = {}) {
    let named = into;
    beginning.current = true;
    const opened = await Meeting.open(from, {
      into,
      byButton,
      own: {
        left: (id) => {
          if (named === id) named = undefined;
          own.current.left(id);
        },
      },
      conversation: async () => named ?? conversationNow(),
      keepPicture,
      onWords: (text) => { if (isCall(text)) void called(text); },
      onState: (now) => { if (!gone.current) setRecording((was) => (was ? { ...was, ...now } : was)); },
    }).catch((e: unknown) => {
      beginning.current = false;
      throw e;
    });
    if (gone.current) {
      opened.leave();
      return;
    }
    meeting.current = opened;
    beginning.current = false;
    const words = takeSaid(heard);
    if (words.length > 0) void settled(words).then(() => opened.askedWith(textsOf(words)));
    setCutOff(null);
    const isQuiet = opened.record.byButton === true;
    setRecording({ began: opened.record.began, deaf: false, waiting: 0, failing: false, pc: false, pictures: null, byButton: isQuiet, untold: isQuiet });
    // What people say to each other goes to nobody but who writes it down: the voice hears what is said to it with the button.
    wantsOpen.current = false;
    hear(false);
  }

  /** Pressed where nobody wants to speak, so the voice says nothing of it either, and gives up what it is saying. */
  async function beginByButton() {
    if (beginning.current || meeting.current) return;
    beginning.current = true;
    setBeginning(true);
    if (!presenting.current) talk.current?.leave(true);
    try {
      const why = await heldUp();
      if (gone.current) return;
      if (why) showAlert(t(`voice.meeting.heldUp.${why}`), 'warning');
      else await record('', { byButton: true });
    } catch (e) {
      micFailed(e);
    } finally {
      beginning.current = false;
      if (!gone.current) setBeginning(false);
    }
  }

  /** Somebody in the meeting may have spoken to the voice. */
  async function called(text: string) {
    if (!talk.current) await start(true);
    talk.current?.tell(calledIn(text));
  }

  const micFailed = (e: unknown) => {
    if (!gone.current) showAlert(e instanceof MicDenied ? t('voice.micDenied') : t('voice.failed', { reason: whyFailed(e) }), 'error');
  };

  async function hearPc() {
    try {
      await meeting.current?.hearPc(() => { if (!gone.current) showAlert(t('voice.meeting.pcEnded'), 'warning'); });
    } catch (e) {
      if (gone.current) return;
      // Closing the browser's choice is no failure.
      if (e instanceof DOMException && e.name === 'NotAllowedError' && pcSource() === 'tab') return;
      showAlert(t(pcSource() === 'tab' ? 'voice.meeting.tabSilent' : 'voice.meeting.pcSilent'), 'warning');
    }
  }

  async function takePictures() {
    try {
      await meeting.current?.takePictures((failed) => {
        if (gone.current) return;
        showAlert(failed === null ? t('voice.meeting.pictures.ended') : t('voice.meeting.pictures.failed', { reason: whyFailed(failed) }), 'warning');
      });
    } catch (e) {
      // Picking no window is no failure.
      if (gone.current || (e instanceof DOMException && (e.name === 'NotAllowedError' || e.name === 'AbortError'))) return;
      showAlert(t('voice.meeting.pictures.failed', { reason: whyFailed(e) }), 'error');
    }
  }

  const told = () => setRecording((was) => (was ? { ...was, untold: false } : was));

  /** With earphones on, or when it was begun by the button, the others do not hear the voice say that the meeting is written down. */
  function tellOthers() {
    navigator.clipboard.writeText(t('voice.meeting.notice.others')).then(() => {
      told();
      showAlert(t('voice.meeting.told'), 'success');
    }, () => showAlert(t('voice.meeting.notice.others'), 'info'));
  }

  async function finishMeeting() {
    const now = meeting.current;
    if (!now) return;
    setRecording((was) => (was ? { ...was, ending: true, deaf: false } : was));
    const isWhole = await now.end();
    if (gone.current) return;
    if (!isWhole) {
      setRecording((was) => (was ? { ...was, ending: false } : was));
      showAlert(t('voice.meeting.unsaved'), 'error');
      return;
    }
    meeting.current = null;
    setRecording(null);
    await askForMinutes(now.record);
  }

  async function askForMinutes(record: MeetingRecord) {
    handing.current = true;
    try {
      const conversation = await handOver(record);
      forget();
      if (gone.current) return;
      setCutOff(null);
      if (conversation === null) showAlert(t('voice.meeting.nothing'), 'warning');
      else setHandedTo(conversation);
    } catch (e) {
      if (gone.current) return;
      setCutOff(record);
      showAlert(t('voice.meeting.handFailed', { reason: whyFailed(e) }), 'error');
    } finally {
      handing.current = false;
    }
  }

  // The browser keeps one record: another meeting begun now would take the place of the one that is not over.
  async function heldUp() {
    if (handing.current) return 'handing';
    if (await isElsewhere()) return 'elsewhere';
    const left = unfinished();
    if (!left) return null;
    if (!gone.current) setCutOff(left);
    return 'stopped';
  }

  const recorder: Recorder = {
    isOffered: () => dictates.current,
    isOn: () => meeting.current !== null || beginning.current,
    isHeldUp: heldUp,
    begin: (about, heard) => record(about, { heard }),
    end: () => void finishMeeting(),
  };

  /** Turned on by the agent's card, which the person pressed on this page. */
  async function startAsked({ meeting: isMeetingAsked, about, conversation }: VoiceAsk): Promise<NotStarted | null> {
    if (!isMeetingAsked) return start(false);
    let why: NotStarted | null = null;
    const done = await runMeeting(RECORD, { about }, {
      ...recorder,
      begin: (words) => record(words, { into: conversation }).catch((e: unknown) => {
        why = whyNoMic(e);
        throw e;
      }),
    });
    if (done.outcome === 'elsewhere' || done.outcome === 'stopped' || done.outcome === 'handing') return done.outcome;
    const { error, next } = done.result as { error?: string; next?: string };
    if (error !== undefined) return why ?? 'failed';
    // The meeting is written down from here on, also when the voice itself cannot be had.
    if (stateNow.current === 'off') await start(true);
    if (next) talk.current?.tell(next);
    return null;
  }

  async function hindered(isMeetingAsked: boolean): Promise<NotStarted | null> {
    if (!offered) return 'not-offered';
    if (!isMeetingAsked) return null;
    return dictates.current ? heldUp() : 'no-dictation';
  }

  const asked = useRef({ startAsked, hindered });
  asked.current = { startAsked, hindered };
  useEffect(() => (offered ? offerVoice({
    stands: () => ({ voice: stateNow.current === 'off' ? 'off' : 'on', recording: meeting.current !== null }),
    hinders: (isMeetingAsked) => asked.current.hindered(isMeetingAsked),
    start: (ask) => asked.current.startAsked(ask),
  }) : undefined), [offered]);

  function tapped() {
    if (!offered || speaksElsewhere()) return;
    if (meeting.current) {
      if (state === 'off') void start(true).then(() => talk.current?.ask());
      else if (state !== 'opening') talk.current?.ask();
    } else if (state === 'off') void start(false);
    else if (state === 'opening') return;
    else if (presenting.current) {
      if (open) hear(false);
      else talk.current?.ask();
    } else {
      wantsOpen.current = !open;
      hear(!open);
    }
  }

  function held() {
    if (!offered || speaksElsewhere()) return;
    let isDown = true;
    const press = () => {
      if (!isDown || speaksElsewhere() || !talk.current) return;
      // The talk stands still no longer, also with the settings open.
      setResting(false);
      talk.current.press();
    };
    release.current = () => {
      isDown = false;
      talk.current?.letGo();
    };
    if (state === 'off') void start(true).then(press);
    else press();
  }

  function letGo() {
    const end = release.current;
    release.current = null;
    end?.();
  }

  const does = useRef({ tapped, held, letGo });
  does.current = { tapped, held, letGo };
  const press = useRef<Press>(undefined as never);
  press.current ??= new Press({ tap: () => does.current.tapped(), hold: () => does.current.held(), letGo: () => does.current.letGo() });

  const key = offered ? prefs.voiceKey : NO_KEY;
  useEffect(() => {
    const native = nativeVoice();
    native?.key(key === NO_KEY ? '' : key);
    return key === NO_KEY ? undefined : watchKey(key, press.current, native !== undefined);
  }, [key]);
  useEffect(() => {
    nativeVoice()?.on((e) => {
      if (gone.current) return;
      if (e.what === 'down') return;
      if (e.what === 'held') press.current.held();
      else if (e.what === 'up') press.current.told();
      else if (e.what === 'end') endTalk();
      else if (e.what === 'mic') does.current.tapped();
      else if (e.what === 'taken' && e.taken) showAlert(t('voice.key.taken', { key: getPersonalPrefs().voiceKey }), 'warning');
    });
  }, []);

  const on = state !== 'off';
  useEffect(() => {
    if (!on) return;
    // Before the screens, whose own Esc stops an answer; what covers the screen is closed first.
    const esc = (e: KeyboardEvent) => {
      if (e.key !== 'Escape' || e.isComposing || document.querySelector(`${ESC_OWNERS}, [role="dialog"]:not([hidden])`)) return;
      e.preventDefault();
      e.stopPropagation();
      endTalk();
    };
    window.addEventListener('keydown', esc, true);
    return () => window.removeEventListener('keydown', esc, true);
  }, [on]);

  const sampler = () => (samples.current ??= new Samples(openModel));

  function pick(choice: { voiceName: string } | { voiceTone: Tone }) {
    const now = { voiceName: voice, voiceTone: tone, ...choice };
    if (now.voiceName !== voice || now.voiceTone !== tone) {
      setPicked((was) => ({ ...was, ...choice }));
      saveSettings(choice).then((r) => {
        setPersonalPrefs(r);
        setPicked((was) => Object.fromEntries(Object.entries(was).filter(([key, value]) => !(key in choice) || value !== now[key as keyof typeof now])));
      }, () => showAlert(t('voice.pick.failed'), 'error'));
    }
    const name = now.voiceName;
    // It speaks and hears again once the settings are closed.
    quiet.current.sample = true;
    settleRest();
    setResting(true);
    setHeard(name);
    const over = () => { if (!gone.current) setHeard((now) => (now === name ? null : now)); };
    sampler().play(name, now.voiceTone, t('voice.sample')).then(over, (e) => {
      over();
      if (!gone.current) showAlert(t('voice.sample.failed', { reason: whyFailed(e) }), 'error');
    });
  }

  function pickPresenting(voiceWhilePresenting: 'closed' | 'open') {
    saveSettings({ voiceWhilePresenting }).then((r) => {
      setPersonalPrefs(r);
      if (presenting.current) hear(voiceWhilePresenting === 'open');
    }, () => showAlert(t('voice.presenting.failed'), 'error'));
  }

  const pickKey = useCallback((voiceKey: string | null) => {
    saveSettings({ voiceKey }).then(setPersonalPrefs, () => showAlert(t('voice.key.failed'), 'error'));
  }, []);

  function pickLogo(voiceLogo: 'shown' | 'hidden') {
    saveSettings({ voiceLogo }).then(setPersonalPrefs, () => showAlert(t('voice.logo.failed'), 'error'));
  }

  function openSettings(opened: boolean) {
    setSettingsOpen(opened);
    if (opened) return;
    samples.current?.stop();
    quiet.current.sample = false;
    settleRest();
    setResting(false);
  }

  function showCaptions(shown: boolean) {
    if (shown) localStorage.removeItem(CAPTIONS_OFF);
    else localStorage.setItem(CAPTIONS_OFF, '1');
    setCaptionsShown(shown);
  }

  useFramePart('captions', on ? (captionsShown ? 'on' : 'off') : null, (way) => showCaptions(way === 'on'));

  const small = useSmallWindow();
  const byItself = useOpensByItself();
  useFramePart('small_window', offered && canOpenByItself() ? (byItself ? 'on' : 'off') : null, (way) => setOpensByItself(way === 'on'));
  useEffect(() => (on && byItself && canOpenByItself() ? openByItself() : undefined), [on, byItself]);
  // Nothing would be drawn in it any more.
  useEffect(() => closeSmallWindow, []);

  const ready = on && state !== 'opening';
  // Also when the agent was told to change it, in this talk or elsewhere.
  useEffect(() => { if (ready && !settingsOpen) changeVoice.current?.(); }, [ready, settingsOpen, voice, tone]);

  // It goes on by itself on the page that was loaded anew, as it was. Its words need a conversation, so the person's own is known first.
  const isHomeKnown = useHome().kind !== 'pending';
  const goesOn = useRef(talkBefore?.isOn === true);
  useEffect(() => {
    if (!offered || !isHomeKnown || !goesOn.current || !talkBefore) return;
    goesOn.current = false;
    if (stateNow.current === 'off') void start(!talkBefore.isOpen, talkBefore.work);
  }, [offered, isHomeKnown]);

  /** Takes away the notice that it ended. */
  const endedTold = useRef<(() => void) | null>(null);

  function tellEnded(code: string) {
    const again = canTurnOnAgain(code);
    endedTold.current = showAlert(t('voice.ended'), again ? 'info' : 'error', null, {
      detail: wordsOf(code), icon: 'micOff', urgent: true,
      // As a tap of the logo, but never one that closes the microphone of a voice that is on again.
      ...(again ? { action: { label: t('voice.again'), onPress: () => { if (!gone.current && stateNow.current === 'off') does.current.tapped(); } } } : {}),
    });
  }

  /**
   * `forHeld`: only what is said while the person holds is heard, and nothing is said first.
   * @param before given on a page that was loaded anew for the person: the work under way then, null for none
   */
  async function start(forHeld: boolean, before?: Unfinished | null): Promise<NotStarted | null> {
    let why: NotStarted | null = null;
    endedTold.current?.();
    endedTold.current = null;
    endsOnceOpen.current = false;
    byApp.current = pageShown()?.voice;
    wanted.current = spokenWith();
    setState('opening');
    wantsOpen.current = !forHeld;
    presenting.current = false;
    setOpen(!forHeld);
    setBlocked(false);
    setDeaf(false);
    setTaking(false);
    setStepping(false);
    setUnanswered(false);
    setCaptions(NO_CAPTIONS);
    setHearing(NO_HEARING);
    setHandedTo(null);
    openSettings(false);
    kept.current.begin();
    let openErrands = 0;
    const isAgain = said.current.toString() !== '';
    const idle = () => talk.current?.idle === true;
    const addresses = new Addresses();
    const tell = (text: string) => {
      addresses.see(text);
      talk.current?.tell(text);
    };
    const writing = new Writing(addresses);
    const now: Surface = new Surface({
      tell, idle, onWalk,
      // A result of the agent is told to its end first.
      leave: () => handed.isTelling || talk.current?.leave() === true,
      onStep: () => { if (!gone.current) setStepping(true); },
    });
    const handed: Errands = new Errands({
      agent: openAgent({
        defaultChat,
        own: own.current,
        onOpened: (id) => { if (!gone.current) setHandedTo(id); },
        onApp: async (look, isStopped) => {
          const app = now.forAgent();
          return app ? answerApp(app, look, isStopped) : { ok: false, reason: 'app-closed' };
        },
      }),
      brief: (request, words, more) => briefFor(now.current, request, words, addresses.latest(MAX_ADDRESSES), more),
      tell, idle,
      waiting: () => getPersonalPrefs().voiceWaiting,
      onHandedOn: (request) => { flagged(said.current.handOn(request)); },
      onState: (errandsNow) => {
        // The agent may have changed what the person prefers.
        if (errandsNow.open < openErrands && !gone.current) getSettings().then(setPersonalPrefs, () => undefined);
        openErrands = errandsNow.open;
        if (!gone.current) setErrands(errandsNow);
      },
    });
    const update = new AppUpdate();
    surface.current = now;
    handedOn.current = handed;
    now.show(pageShown());
    const turnOff = () => {
      changeVoice.current = null;
      talk.current = null;
      surface.current = null;
      handedOn.current = null;
      handed.end();
      now.close();
      if (gone.current) return;
      openSettings(false);
      setState('off');
    };
    const failed = (e: unknown) => {
      why = whyNoMic(e);
      turnOff();
      if (gone.current) return;
      const denied = e instanceof DOMException && (e.name === 'NotAllowedError' || e.name === 'NotFoundError');
      showAlert(denied ? t('voice.micDenied') : t('voice.failed', { reason: whyFailed(e) }), 'error');
    };
    const connect = async (first: () => Promise<string | null>) => {
      let spoken = wanted.current;
      // The server knows the person's own: what is not kept, or not yet, is named.
      const named = spoken.name === getPersonalPrefs().voiceName ? '' : spoken.name;
      let replaced = false;
      said.current.end();
      // This model knows of the talks before only what these lines tell it.
      if (!said.current.all.some((line) => line.names)) knowNames([]);
      const before = said.current.toString();
      addresses.see(before);
      const opened = await Talk.open({
        // A meeting holds the microphone anyway, and what is said to the voice in it is answered at once.
        openSound: (events) => openSound({ ...events, keepsMic: () => meeting.current !== null }),
        openModel: async (setup, events) => openModel({
          instructions: toneWords(spoken.tone) + instructionsFor(now.current) + (getPersonalPrefs().voiceWaiting.takingOn ? '' : NO_TAKING_ON) + before, tools: [...await now.tools(), WRITE_TOOL, UPDATE_TOOL, ...MEETING_TOOLS, ...setup.tools], ...(named ? { voice: named } : {}),
        }, events),
        instructions: '',
        tools: handed.tools,
        onlyHeld: forHeld,
        runTool: async (name, args, words) => {
          const done = await (isErrand(name) ? handed.run(name, args, words) : isUpdate(name) ? update.run()
            : isMeeting(name) ? runMeeting(name, args, recorder, words) : now.run(name, args));
          addresses.see(done.result);
          return done;
        },
        isOfWords: isWriting,
        runWords: (args, words, takenBack) => writing.run(args, words, takenBack),
        onState: (told) => {
          if (replaced) return;
          setState(told);
          meeting.current?.speaksItself(told === 'speaking');
          if (told === 'speaking' || told === 'hearing') {
            setStepping(false);
            setUnanswered(false);
          }
        },
        onUnanswered: () => { if (!replaced) setUnanswered(true); },
        onCaptions: (told) => {
          if (replaced) return;
          said.current.hear(told);
          setCaptions(told);
        },
        onHearing: (told) => { if (!replaced) setHearing(told); },
        onBlocked: setBlocked,
        onDeaf: setDeaf,
        onTaking: (now) => { if (!replaced) setTaking(now); },
        onRefused: () => {
          if (replaced || gone.current) return;
          setOpen(false);
          if (!presenting.current) wantsOpen.current = false;
          showAlert(t('voice.mic.refused'), 'error');
        },
        onLost: (side) => { if (!gone.current) showAlert(t(`voice.${side}.lost`), 'warning'); },
        // A result is told before the walk goes on.
        onIdle: (after) => {
          if (update.idle(after)) return;
          // The page may go now, and takes along what was broken into, not what was told to its end.
          handed.endTelling();
          if (!now.leavesPage(after) && !handed.idle(after)) now.idle(after);
        },
        onGivenUp: (name, args) => handed.notBegun(name, args),
        onSpokenTo: () => {
          handed.spokenTo();
          update.spokenTo();
          now.spokenTo();
        },
        onEnd: (reason) => {
          if (replaced) return;
          turnOff();
          if (reason && !gone.current) tellEnded(reason);
        },
      });
      talk.current = opened;
      // The person left while it was opening.
      if (gone.current || endsOnceOpen.current) {
        opened.close();
        return;
      }
      if (mustRest()) opened.rest(true);
      // Closed since it was called: a meeting was begun by the button meanwhile.
      if (!forHeld && !wantsOpen.current) opened.hearOnlyHeld(true);
      changeVoice.current = () => {
        // The person's choices may be read only after this was opened.
        spoken = { ...spoken, name: spoken.name || wanted.current.name };
        if (wanted.current.name === spoken.name && wanted.current.tone === spoken.tone) return;
        changeVoice.current = null;
        replaced = true;
        talk.current = null;
        opened.close();
        setTaking(false);
        // What was being told is told again by the new voice.
        handed.anew();
        now.anew();
        setState('opening');
        setCaptions(NO_CAPTIONS);
        setHearing(NO_HEARING);
        connect(async () => takenOver()).then(() => {
          // A closed microphone stays closed with another voice.
          talk.current?.hearOnlyHeld(presenting.current ? getPersonalPrefs().voiceWhilePresenting === 'closed' : !wantsOpen.current);
        }, failed);
      };
      const words = await first();
      if (words !== null && talk.current === opened) opened.tell(words);
    };
    await connect(async () => {
      const words = before !== undefined ? reloaded() : forHeld ? null : isAgain ? backAgain() : greetingOf(now.current, await now.walkLabel());
      return beginning.current || meeting.current ? null : words;
    }).catch(failed);
    if (before && talk.current) handed.goOn(before);
    return why;
  }

  // Closed otherwise, it hears only while the person holds to speak or asks their one question.
  const wantsMic = ready && (open || state === 'hearing');
  const micOpening = wantsMic && taking;
  const micOpen = wantsMic && !taking;
  const micClosed = ready && !wantsMic;
  const doing: OrbState = state === 'off' || state === 'opening' || micOpening ? 'opening'
    : blocked ? 'blocked'
      : (state === 'listening' && (!open || deaf)) || (state === 'hearing' && deaf) ? 'muted'
        : stepping && state === 'thinking' ? 'next' : state;
  const meetingWords = recording === null ? null : recording.ending ? t('voice.meeting.ending') : recording.deaf ? t('voice.meeting.deaf')
    : t('voice.meeting.on', { time: formatClock(recording.began) });
  // Also with the microphone closed again: words said with the button held leave it as it was before.
  const isMissed = unanswered && (doing === 'listening' || doing === 'muted') && !deaf && !elsewhere && !resting;
  // What it does with the words said to it comes first: that the meeting is written down stands in the panel all the while.
  const stateWords = isMissed ? t('voice.unanswered') : meetingWords !== null && (!on || state === 'listening') ? meetingWords : elsewhere ? t('voice.dictating') : resting ? t('voice.resting') : doing === 'muted' && !deaf ? t('voice.closed')
    : t(`voice.${doing}`);
  // The small windows have one line for both, and the notice stands until somebody speaks: the meeting is to be plain there all the while.
  const windowWords = isMissed && meetingWords !== null ? meetingWords : stateWords;

  const inApp: Omit<NativeShown, 'view'> | null = !on && meetingWords === null ? null : {
    state: state === 'off' ? 'listening' : micClosed && meetingWords === null && state === 'listening' ? 'closed' : state === 'opening' || micOpening ? 'thinking' : state as TalkState,
    // An app from before `shape` draws the state alone, and takes no state it does not know.
    ...(on && (doing === 'opening' || doing === 'blocked') ? { shape: doing } : {}),
    words: windowWords, person: captionsShown ? captions.person : '', model: captionsShown ? captions.model : '',
  };
  useEffect(() => {
    const native = nativeVoice();
    if (!on || !native) return;
    const timer = setInterval(() => native.level(loudness(talk.current?.level() ?? 0)), LEVEL_MS);
    return () => clearInterval(timer);
  }, [on]);

  const drag = useRef<{ x: number; y: number; from: ReturnType<typeof rememberedPlace>; moved: boolean } | null>(null);
  function onPointerDown(e: PointerEvent<HTMLButtonElement>) {
    if (e.button !== 0) return;
    // The caret stays where the person writes: that is where words written down go.
    e.preventDefault();
    e.currentTarget.setPointerCapture?.(e.pointerId);
    drag.current = { x: e.clientX, y: e.clientY, from: place, moved: false };
    press.current.down();
  }
  function onPointerMove(e: PointerEvent<HTMLButtonElement>) {
    const d = drag.current;
    if (!d || release.current || (!d.moved && Math.hypot(e.clientX - d.x, e.clientY - d.y) < DRAG_PX)) return;
    if (!d.moved) press.current.cancel();
    d.moved = true;
    setPlace(placeAt(e.clientX, e.clientY));
  }
  function onPointerUp() {
    const d = drag.current;
    drag.current = null;
    if (d?.moved) rememberPlace(place);
    else press.current.up();
  }

  const stopped = recording === null ? cutOff : null;
  const there = offered && (on || !!recording || !!stopped || prefs.voiceLogo !== 'hidden');
  const hasPanel = on || !!recording || !!stopped;
  const clear = useClear(root, place, there, hasPanel);
  const stands = clear.at ?? place;
  const label = t(recording ? 'voice.logo.askInMeeting' : !on ? 'voice.start' : presenting.current && !open ? 'voice.logo.ask' : open ? 'voice.logo.close' : 'voice.logo.open');
  const level = () => talk.current?.level() ?? 0;
  const orb = resting || elsewhere ? 'muted' : doing;
  const inSmallWindow = <SmallWindow orb={on ? orb : null} words={on || recording ? windowWords : t('voice.window.off')} captions={on && captionsShown ? captions : NO_CAPTIONS} hearing={on && captionsShown ? hearing : NO_HEARING}
    level={level} label={label} isMicClosed={micClosed} press={press.current} voiceKey={key} onTap={tapped} onEnd={endTalk} inApp={inApp} />;
  if (!there) return inSmallWindow;
  return (
    <div data-find="off" ref={root} data-moved={clear.lift > 0 || clear.panel !== null || undefined} data-over={page ? 'app' : 'console'} className={cx('voice', on && 'voice--on', recording && 'voice--records', stands && 'voice--placed')}
      style={stands ? { left: stands.x, top: stands.y } : clear.lift ? { marginBottom: clear.lift } : undefined}
      data-side={stands && stands.x < window.innerWidth / 2 ? 'left' : 'right'} data-end={stands && stands.y < window.innerHeight / 2 ? 'top' : 'bottom'}>
      {hasPanel && (
        <VoicePanel spot={clear.panel} height={clear.height} shown={captionsShown} words={!on && stopped ? t('voice.meeting.stopped') : stateWords} captions={on ? captions : NO_CAPTIONS} hearing={on ? hearing : NO_HEARING}
          note={recording?.failing ? t('voice.meeting.failing', { count: recording.waiting }) : recording && stateWords !== meetingWords ? meetingWords ?? undefined
            : on && stopped ? t('voice.meeting.stopped') : undefined}
          notice={recording?.untold && !recording.ending && (
            <Alert tone="info" compact className="voice-panel__notice" data-testid="voice-meeting-untold" onClose={told}>
              {t('voice.meeting.untold')}<q>{t('voice.meeting.notice.others')}</q>
            </Alert>
          )}>
          {on && !recording && !stopped && dictates.current && (
            <Button variant="secondary" size="sm" data-testid="voice-meeting-begin" busy={isBeginning} onClick={() => void beginByButton()}>{t('voice.meeting.begin')}</Button>
          )}
          {recording && <Button variant="primary" size="sm" data-testid="voice-meeting-end" disabled={recording.ending} onClick={() => void finishMeeting()}>{t('voice.meeting.end')}</Button>}
          {recording && !recording.ending && !recording.pc && pcSource() && (
            <Button variant="ghost" size="sm" data-testid="voice-meeting-pc" onClick={() => void hearPc()}>{t(`voice.meeting.${pcSource()!}`)}</Button>
          )}
          {(recording?.pc || recording?.byButton) && <Button variant="ghost" size="sm" data-testid="voice-meeting-tell" onClick={tellOthers}>{t('voice.meeting.tell')}</Button>}
          {recording && !recording.ending && canPicture() && (recording.pictures === null
            ? <Button variant="ghost" size="sm" data-testid="voice-meeting-pictures" onClick={() => void takePictures()}>{t('voice.meeting.pictures')}</Button>
            : <Button variant="ghost" size="sm" data-testid="voice-meeting-pictures-off" onClick={() => meeting.current?.leavePictures()}>{t('voice.meeting.pictures.stop', { count: recording.pictures })}</Button>)}
          {stopped && (
            <>
              <Button variant="primary" size="sm" data-testid="voice-meeting-on" onClick={() => void record(stopped, { into: stopped.rows.at(-1)?.at ?? stopped.into }).catch(micFailed)}>{t('voice.meeting.goOn')}</Button>
              <Button variant="ghost" size="sm" data-testid="voice-meeting-finish" onClick={() => void askForMinutes(stopped)}>{t('voice.meeting.finish')}</Button>
            </>
          )}
          {walk.label !== null && ready && walk.state !== 'on' && (
            <Button variant="ghost" size="sm" data-testid="voice-walk" onClick={() => surface.current?.begin()}>
              {walk.state === 'paused' ? t('voice.walkOn', { label: walk.label }) : walk.label}
            </Button>
          )}
          {errands.open > 0 && <span data-testid="voice-errand">{t(errands.waits ? 'voice.errand.waits' : 'voice.errand')}</span>}
          {handedTo && (
            <ButtonLink variant={errands.waits ? 'primary' : 'ghost'} size="sm" href={sessionPath(handedTo)} data-testid="voice-conversation">{t('voice.errand.open')}</ButtonLink>
          )}
          {ready && volume === 0 && (
            <Button variant="ghost" size="sm" data-testid="voice-unsilence" onClick={() => chooseSound({ volume: audible.current || UNSILENCED })}>{t('voice.silenced')}</Button>
          )}
          {ready && (
            <VoiceSettings open={settingsOpen} onOpen={openSettings} voice={voice} heard={heard} onVoice={(voiceName) => pick({ voiceName })}
              sound={<SoundSettings hears={() => talk.current?.hears() ?? 0} onTry={() => void sampler().chime()} />}>
              <h3>{t('voice.tone')}</h3>
              <Segmented sm aria-label={t('voice.tone')} value={tone} onChange={(voiceTone) => pick({ voiceTone })}
                options={TONES.map((value) => ({ value, label: t(`voice.tone.${value}`), testId: `voice-tone-${value}` }))} />
              <h3>{t('voice.presenting')}</h3>
              <Segmented sm aria-label={t('voice.presenting')} value={prefs.voiceWhilePresenting} onChange={pickPresenting}
                options={(['closed', 'open'] as const).map((value) => ({ value, label: t(`voice.presenting.${value}`), testId: `voice-presenting-${value}` }))} />
              <h3>{t('voice.captions')}</h3>
              <Segmented sm aria-label={t('voice.captions')} value={captionsShown ? 'on' : 'off'} onChange={(v) => showCaptions(v === 'on')}
                options={(['on', 'off'] as const).map((value) => ({ value, label: t(`voice.captions.${value}`), testId: `voice-captions-${value}` }))} />
              {canOpenByItself() && (
                <>
                  <h3>{t('voice.window.byItself')}</h3>
                  <Segmented sm aria-label={t('voice.window.byItself')} value={byItself ? 'on' : 'off'} onChange={(v) => setOpensByItself(v === 'on')}
                    options={(['on', 'off'] as const).map((value) => ({ value, label: t(`voice.window.byItself.${value}`), testId: `voice-window-${value}` }))} />
                </>
              )}
              <h3>{t('voice.logo')}</h3>
              <Segmented sm aria-label={t('voice.logo')} value={prefs.voiceLogo} onChange={pickLogo}
                options={(['shown', 'hidden'] as const).map((value) => ({ value, label: t(`voice.logo.${value}`), testId: `voice-logo-${value}` }))} />
              {/* A phone has no keys to press. */}
              {window.matchMedia?.('(pointer: fine)').matches && <VoiceKeyChoice value={prefs.voiceKey} onPick={pickKey} />}
            </VoiceSettings>
          )}
          {ready && canOpenSmallWindow() && (
            <Button variant="ghost" size="sm" data-testid="voice-window" onClick={() => { if (small) closeSmallWindow(); else void openSmallWindow().then((opened) => { if (!opened) showAlert(t('voice.window.failed'), 'error'); }); }}>
              {t(small ? 'voice.window.close' : 'voice.window.open')}
            </Button>
          )}
          {on && <Button variant="ghost" size="sm" data-testid="voice-end" data-voice-ends onClick={endTalk}><Icon name="close" />{t('voice.stop')}</Button>}
        </VoicePanel>
      )}
      <button type="button" className="voice-logo" aria-label={label} title={label} aria-pressed={on} data-testid="voice" data-mic={micOpen || recording ? 'open' : 'closed'}
        data-state={on ? doing : 'off'}
        onPointerDown={onPointerDown} onPointerMove={onPointerMove} onPointerUp={onPointerUp}
        onPointerCancel={() => { drag.current = null; press.current.cancel(); }} onContextMenu={(e) => e.preventDefault()}
        // A press from the keyboard or an assistive tool has no pointer.
        onClick={(e) => { if (e.detail === 0) tapped(); }}>
        {on ? <Orb state={orb} level={level} /> : <Icon name="audioLines" />}
        {recording && <span className="voice-logo__records" aria-hidden="true" />}
        {/* The muted orb says it by itself. */}
        {micClosed && !recording && orb !== 'muted' && <span className="voice-logo__mic" aria-hidden="true"><MicOff /></span>}
      </button>
      {inSmallWindow}
    </div>
  );
}
