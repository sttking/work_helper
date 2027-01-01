import { OVER_MS, type Speech } from './ear';
import type { Model, ModelEvents, Unanswered, VoiceTool, When } from './model';
import type { Sound, SoundEvents } from './sound';

// Who speaks when. A voice stops the sound, however short the word, without anybody knowing yet what was said or to whom; the model says
// whether it was meant for it. When it was not, as with a nod, the sound goes on from the very place it stopped. A cough or a cup changes nothing.

/** The tool by which the model says that what it heard was not meant for it. */
export const CARRY_ON: VoiceTool = {
  name: 'carry_on',
  description: 'Call this, and say nothing, when what you just heard was not said to you: people talking with each other, somebody on the '
    + 'phone, an announcement, a nod such as "yes" or "I see" while you speak, or noise. What you were saying then goes on where it stopped. One word can be '
    + 'said to you: at "wait", "no" or "stop" do not call this, but say in two or three words that you stopped, and listen. A "yes" or "no" that answers what you asked is said to you too. '
    + 'That you cannot do what somebody asks of you is no reason to call this: hand it on, or say that it cannot be done.',
};

/** The tool by which the model goes off for a person who asks for that. */
export const TURN_OFF: VoiceTool = {
  name: 'turn_off',
  description: 'Turns you off, as the button beside your logo does: you hear and say nothing more until the person presses to call you again. Call it at once, '
    + 'and yourself, when they plainly ask for you to be turned off, closed or ended ("turn the voice off", "\uBCF4\uC774\uC2A4 \uAEBC \uC918"). "Stop", "wait", "enough" or "be quiet" only stop what you '
    + 'are saying: do not call it for them. Nor for the sound or the microphone alone, nor for closing something on the screen. When it is not plain, ask whether they want you off, and call it only '
    + 'after they say so. What the agent works on goes on without you.',
};
const GOES_OFF = { goesOff: true, next: 'Say in one short sentence that you are going off, unless you have just said so. You are off once it was heard. When '
  + 'they say something more to you before that, you stay on: answer it, and call this again only if they still want you off.' };
const STAYS_ON = { goesOff: false, error: 'You go off only on words the person has just said to you. Nobody asked for it now, so you stay on.' };

/** Frames of 32 ms kept from before speech was noticed, so that its first sound is not lost. */
const LEAD_FRAMES = 12;
/** The model said neither yes nor no in this time after the person's last word: the sound goes on. */
const VERDICT_MS = 3_000;
/** The model owes words and none came in this time: it is asked again, this many times. */
const REPLY_MS = 4_000;
/** Words longer than this may be there to be written down, and take the model a part of their own time before it says or calls anything. */
const LONG_MS = 5_000;
const WRITES_IN = 0.3;
const ASK_AGAIN = 2;
/** Shorter than this, sound that runs out is not heard to. */
const GAP_MS = 60;
/** The microphone stays open so much longer than the button is held: people let go on their last syllable. */
const TAIL_MS = 200;
/** Asked to hear one question, the microphone closes again when nobody has begun by then. */
const ASK_MS = 8_000;
/** Told to leave what it is saying, it is let come to the end of its sentence, but no longer than this. */
const LEAVE_MS = 2_500;
const SENTENCE_ENDS = /[.?!\u3002]\s*$/;
/** The same step that came to the same nothing this many times, with nobody speaking and nothing new to tell in between, is told to the model as given up. */
const SAME_AGAIN = 4;
const giveUp = (tool: string, times: number) => `You called ${tool} ${times} times and it came to the same each time. Do not call it again. `
  + 'Tell the person now, in one sentence, what you could not do and why. Do not say that it was done.';
const NOT_DONE = { notDone: 'The person spoke before this began.' };
/** So much of what was heard tells the model where to go on. */
const HEARD_CHARS = 120;
/** So many things said are kept, for what is asked of the agent later. */
const MAX_UTTERANCES = 60;
/** Of these, so many of the last may belong to words that are to be written down. */
const MAX_DICTATED = 12;
const GO_ON = 'You were cut off by speech or noise that was not meant for you. Go on from the exact point you had reached; if you had not begun '
  + 'to speak of the last result you were given, begin. Do not repeat anything and do not mention the interruption.';

const MEANT = 'What you just heard was said to you: the person pressed a button to speak to you. Answer it now.';

/** How it came that nothing is being said or done: words were said to their end, somebody was answered, or the model said nothing. */
export type Idle = 'said' | 'answered' | 'nothing';

export type TalkState = 'listening' | 'hearing' | 'thinking' | 'speaking';

/** The words being heard now: the model's, and those of a person it answers. */
export interface Captions { person: string; model: string }
export const NO_CAPTIONS: Captions = { person: '', model: '' };

/** Words that are shown and never kept: whom they were for is not known, or never was. */
export interface Hearing {
  /** What somebody says now. Gone once it is known whom it was for: it is then the captions' `person`, or nobody's. */
  unsure: string;
  /** It was said with the button held, so it is meant for the model. */
  held: boolean;
  /** What was said ahead of the captions' `person`, with a pause between too short for the model to say whom it was for. */
  before: string;
}
export const NO_HEARING: Hearing = { unsure: '', held: false, before: '' };

export interface TalkOptions {
  openSound: (events: SoundEvents) => Promise<Sound>;
  openModel: (setup: { instructions: string; tools: VoiceTool[] }, events: ModelEvents) => Promise<Model>;
  instructions: string;
  tools: VoiceTool[];
  /** See {@link Talk.hearOnlyHeld}. */
  onlyHeld?: boolean;
  /** Never rejects: a failure is a result the model hears. `mustSpeak`: a model that ends its turn without a word on it is asked again. */
  runTool: (name: string, args: Record<string, unknown>, said: Utterance[]) => Promise<Done>;
  /**
   * Whether a step is about what the person has just said, so that what they say next does not take it back: it begins at once beside the
   * others, and is given `said`, what they said until now, and `takenBack`, which tells later whether the model heard of its end.
   */
  isOfWords?: (name: string) => boolean;
  runWords?: (args: Record<string, unknown>, said: Utterance[], takenBack: () => boolean) => Promise<Done>;
  onState: (state: TalkState) => void;
  /** Once each time all that was said has been heard and nothing is being done. */
  onIdle?: (after: Idle) => void;
  /** A step the model asked for was given up before it began, since the person spoke on. */
  onGivenUp?: (name: string, args: Record<string, unknown>) => void;
  /** Somebody said something meant for the model, and it begins to answer. */
  onSpokenTo?: () => void;
  /**
   * Words got no answer, and nothing else is being said or done: the model gave nothing for them, not even that they were not for it, or
   * they were said with the button held. They may still be nobody's to it, as an announcement in a bus.
   */
  onUnanswered?: () => void;
  onCaptions?: (captions: Captions) => void;
  onHearing?: (hearing: Hearing) => void;
  /** The browser plays nothing, or the system has taken the microphone. */
  onBlocked?: (blocked: boolean) => void;
  onDeaf?: (deaf: boolean) => void;
  onLost?: SoundEvents['onLost'];
  /** The microphone was given back while it was closed long, and is being opened again: nothing is heard yet. */
  onTaking?: SoundEvents['onTaking'];
  /** It was not given, so it is closed again. */
  onRefused?: () => void;
  /** Once, last. `reason` is a code (`why.ts`), empty when nothing went wrong. */
  onEnd: (reason: string) => void;
}

/** What a step gave back, and how the model is to speak of it. */
export interface Done { result: unknown; when?: When; mustSpeak?: boolean; /** For the log, one word; left out, read from the result. */ outcome?: string;
  /** It only read what is there, which comes out well however often it is done and brings nobody further. */ looks?: boolean;
  /** Which of several things it read: reading another one is not the same step over again. */ of?: string }

const outcomeOf = ({ outcome, result }: Done) => outcome
  ?? (result && typeof result === 'object' && ('error' in result || (result as { ok?: unknown }).ok === false) ? 'failed' : 'ok');

/** What the person said from one silence to the next; its writing may still come. */
export interface Utterance { text: string; /** It stands in a field already. */ written?: boolean; /** The agent was given it. */ handedOn?: boolean;
  /** What the voice said to it. */ reply?: string; /** The tools the voice did something with for it. */ did?: string[] }

const joined = (before: string, text: string) => [before.trim(), text.trim()].filter(Boolean).join(' ');

interface Step { id: string; name: string; args: Record<string, unknown>; given?: 'up' | 'back' }

export class Talk {
  private sound: Sound | null = null;
  private model: Model | null = null;
  private over = false;
  /** Pieces of sound given to the player and not played yet. */
  private unplayed = 0;
  private lead: Int16Array[] = [];
  /** `held`: a voice was heard while the model was at work, and the model has not been told: it may be a noise. */
  private person: 'quiet' | 'held' | 'speaking' = 'quiet';
  /** The sound stands still until the model says whether it was spoken to. */
  private stopped = false;
  private verdict: ReturnType<typeof setTimeout> | undefined;
  /** The model gave up the rest of what it was saying. */
  private cut = false;
  /** Sound of a turn in which the model said it was not spoken to is not played. */
  private muted = false;
  /** Somebody spoke, and it is not known yet whether it was meant for the model. No step begins until it is. */
  private asking = false;
  /** Steps the model asked for and that have not begun. One is done at a time, so that the rest can still be left out. */
  private steps: Step[] = [];
  private doing: Step | null = null;
  /** A step was done while it was not known whether somebody spoke to the model. */
  private done: (Done & { step: Step }) | null = null;
  /** The model owes words: it was given a result to speak from, or asked to go on. */
  private owed: { again: number; timer: ReturnType<typeof setTimeout> } | null = null;
  /** The model has spoken or called something since its last turn ended. */
  private inTurn = false;
  /** When the sound ran out, until more comes or somebody speaks. */
  private ranOut: number | null = null;
  /** The rest it gave up is asked for once what had come is played. */
  private goesOnSoon = false;
  /** Asked to go off, it does once all it says is heard. */
  private goesOff = false;
  /** What came since the last time it was idle, to be told the next time; null when nothing did. */
  private since: Idle | null = null;
  private captions = NO_CAPTIONS;
  /** Words whose sound has not come yet; the model gives them just before it. */
  private written = '';
  /** What somebody said, until it is known that it was meant for the model. */
  private asked = '';
  private hearing = NO_HEARING;
  /** What was said to the model, the newest last. */
  private utterances: Utterance[] = [];
  /** Of these, what was said since it was last known whom words were for. `meant`: said with the button held, or the model did something for it. */
  private unjudged: { said: Utterance; meant: boolean }[] = [];
  /** The steps of words being done now. */
  private ofWords: Step[] = [];
  /** How often a step came to the same nothing since the person last spoke, something was done, or the model was given something new to tell. */
  private vain = new Map<string, number>();
  private began = 0;
  /** So much longer the model is waited for, since what was said is long. */
  private writesFor = 0;
  /** What was said last was meant for the model. */
  private meant = false;
  /** The model's next words are of a new turn. */
  private anew = true;
  private blocked = false;
  /** The microphone is open only while the person holds a button down; what is said then is meant for the model. */
  private onlyHeld = false;
  private pressed = false;
  /** It was open to everybody before the button was held, and is again afterwards. */
  private opensAgain = false;
  /** The microphone was opened for one question, and closes by itself when that is over. */
  private once = false;
  private unasked: ReturnType<typeof setTimeout> | undefined;
  /** The microphone was asked to open and does not hear yet. */
  private taking = false;
  private resting = false;
  private closing: ReturnType<typeof setTimeout> | undefined;
  /** What the model was given last was said with the button held, and it has not been told so. */
  private sure = false;

  /** When the last word of what the person said was over, until an answer to it is heard. */
  private spokeAt: number | null = null;
  /** Sound came for what the person said, and was thrown away. */
  private dropped = false;
  /** The words were said with the button held, and the model has been told so. */
  private forSure = false;

  private leaving: ReturnType<typeof setTimeout> | undefined;
  /** What still comes of the turn it left is thrown away, until that turn ends. */
  private left = false;
  /** It is left as soon as the model begins the turn it owes. Left before that, its first words would pass for those of the next turn. */
  private leavesOnceBegun = false;

  private constructor(private readonly options: TalkOptions) {}

  static async open(options: TalkOptions): Promise<Talk> {
    const talk = new Talk(options);
    try {
      // The microphone first: the browser asks for it only while the press still counts.
      talk.sound = await options.openSound({ onSpeech: (s) => talk.speech(s), onHeard: (pcm) => talk.heard(pcm),
        onBlocked: (blocked) => { talk.blocked = blocked; options.onBlocked?.(blocked); }, onDeaf: options.onDeaf, onLost: options.onLost,
        onTaking: (taking) => talk.takes(taking), onRefused: () => talk.refused() });
      talk.hearOnlyHeld(options.onlyHeld === true);
      talk.model = await options.openModel({ instructions: options.instructions, tools: [...options.tools, CARRY_ON, TURN_OFF] }, {
        onSound: (pcm) => talk.said(pcm),
        onInterrupted: () => {
          if (talk.asking) talk.cut = true;
          // Their sound will not come.
          talk.written = '';
        },
        onTurnEnd: () => talk.turnEnd(),
        onToolCall: (call) => talk.call(call),
        onToolCancelled: (ids) => talk.cancelled(ids),
        onSaid: (text) => { if (!talk.muted && !talk.left) talk.written += text; },
        onHeard: (text) => talk.understood(text),
        onClosed: (reason) => talk.end(reason),
      });
    } catch (e) {
      talk.over = true;
      talk.sound?.close();
      throw e;
    }
    talk.tellState();
    return talk;
  }

  /** Has the model speak, as if the person had asked. */
  tell(text: string): void {
    // Something new to speak of: what it does for that is not the same step over again.
    this.vain.clear();
    this.haveSpeak(text);
  }

  private haveSpeak(text: string): void {
    this.since = 'said';
    this.spokeAt = null;
    this.captions = NO_CAPTIONS;
    this.tellHearing({ before: '' });
    this.anew = true;
    this.model?.tell(text);
    this.owes(1);
    this.tellState();
  }

  /**
   * Gives up what it is saying at the end of the sentence. False when there was nothing to give up. Somebody who speaks, and what they
   * asked for, come first: then it is left as it is.
   *
   * @param atOnce in the middle of the sentence too
   */
  leave(atOnce = false): boolean {
    if (this.over || this.idle) return false;
    if (atOnce) this.leaveNow();
    else if (!this.busyWithPerson() && this.leaving === undefined) {
      if (this.unplayed > 0) this.leaving = setTimeout(() => this.leaveNow(), LEAVE_MS);
      else this.leaveNow();
    }
    return true;
  }

  private busyWithPerson(): boolean {
    return this.asking || this.pressed || this.person === 'speaking' || !!this.doing || this.steps.length > 0;
  }

  private leaveNow(): void {
    clearTimeout(this.leaving);
    this.leaving = undefined;
    if (this.over || this.busyWithPerson()) return;
    if (this.owed && !this.inTurn) {
      this.leavesOnceBegun = true;
      this.sound?.drop();
      return;
    }
    this.leavesOnceBegun = false;
    this.model?.note('left');
    this.paid();
    if (this.inTurn) this.left = true;
    this.inTurn = false;
    this.written = '';
    this.anew = true;
    this.since ??= 'said';
    this.sound?.drop();
    this.tellState();
    if (this.unplayed === 0) this.settled();
  }

  /** The model begins to speak or calls something. */
  private begins(): void {
    if (!this.leavesOnceBegun) return;
    this.leavesOnceBegun = false;
    this.inTurn = true;
    this.leaveNow();
  }

  get idle(): boolean {
    return !this.over && this.person === 'quiet' && !this.asking && !this.inTurn && !this.goesOnSoon && !this.atWork();
  }

  close(): void {
    this.end('');
  }

  /** How loud what the state is about is now: the voice while it speaks, else what the microphone hears. */
  level(): number {
    const { heard = 0, played = 0 } = this.sound?.level() ?? {};
    return this.person !== 'speaking' && !this.pressed && this.unplayed > 0 ? played : heard;
  }

  /** How loud what the microphone hears is now, whatever the state is about. */
  hears(): number {
    return this.sound?.level().heard ?? 0;
  }

  /** While true, its sound stands still and nothing is heard: the person listens to something else. */
  rest(resting: boolean): void {
    if (this.over || this.resting === resting) return;
    this.resting = resting;
    if (resting) this.sound?.stop();
    this.sound?.mute(resting || (this.onlyHeld && !this.pressed));
    if (!resting && !this.stopped) this.sounds();
  }

  private sounds(): void {
    if (!this.resting) this.sound?.resume();
  }

  /** From now on nothing is heard but what is said between {@link press} and {@link letGo}, or everything is again. */
  hearOnlyHeld(only: boolean): void {
    if (this.over) return;
    if (this.opensAgain) {
      this.opensAgain = !only;
      return;
    }
    if (this.onlyHeld === only) return;
    if (this.pressed) this.shut();
    this.onlyHeld = only;
    this.sound?.mute(only || this.resting);
    // Nobody is to say when words begun before are over.
    if (only && this.person !== 'quiet') this.spokeOut();
    this.tellState();
  }

  /** With the microphone closed: it opens for one question. Called again before that is over, it closes at once. */
  ask(): void {
    if (this.over || !this.onlyHeld) return;
    if (this.pressed) {
      this.letGo();
      return;
    }
    this.press();
    this.once = true;
    if (!this.taking) this.waitForQuestion();
  }

  private waitForQuestion(): void {
    clearTimeout(this.unasked);
    this.unasked = setTimeout(() => this.shut(), ASK_MS);
  }

  private takes(taking: boolean): void {
    this.taking = taking;
    if (this.over) return;
    if (!taking && this.once && this.person === 'held') this.waitForQuestion();
    this.options.onTaking?.(taking);
  }

  /** Closed again, so that it does not look open while nothing is heard, and the next press tries once more. */
  private refused(): void {
    if (this.over) return;
    if (this.pressed) this.shut();
    this.hearOnlyHeld(true);
    this.options.onRefused?.();
  }

  /** The person holds the button: the sound stops at once, and all they say until they let go is one thing said to the model. */
  press(): void {
    if (this.over) return;
    clearTimeout(this.closing);
    if (this.pressed) return;
    this.rest(false);
    this.opensAgain = !this.onlyHeld;
    this.onlyHeld = true;
    this.pressed = true;
    if (this.unplayed > 0 && !this.stopped) this.model?.note('stopped');
    this.stopped = true;
    this.since ??= 'said';
    this.ranOut = null;
    this.sound?.stop();
    if (!this.opensAgain) this.sound?.mute(false);
    if (this.person === 'quiet') {
      this.person = 'held';
      this.lead = [];
    } else {
      // They had begun to speak before they pressed: the ear does not tell of that again.
      if (this.person === 'held') this.listen();
      this.sure = true;
    }
    this.tellState();
  }

  letGo(): void {
    clearTimeout(this.closing);
    if (this.pressed) this.closing = setTimeout(() => this.shut(TAIL_MS), TAIL_MS);
  }

  /** @param ago so long before now the person said their last word */
  private shut(ago = 0): void {
    clearTimeout(this.closing);
    clearTimeout(this.unasked);
    this.once = false;
    this.pressed = false;
    if (this.opensAgain) {
      this.opensAgain = false;
      this.onlyHeld = false;
    } else this.sound?.mute(true);
    this.spokeOut(ago);
    this.tellState();
  }

  private end(reason: string): void {
    if (this.over) return;
    this.over = true;
    clearTimeout(this.verdict);
    clearTimeout(this.closing);
    clearTimeout(this.leaving);
    clearTimeout(this.unasked);
    this.paid();
    this.sound?.close();
    this.model?.close();
    this.options.onEnd(reason);
  }

  private heard(pcm: Int16Array): void {
    if (this.onlyHeld && !this.pressed) return;
    if (this.person === 'speaking') {
      this.model?.hear(pcm);
      return;
    }
    this.lead.push(pcm);
    // Held speech is kept whole: it is given to the model once it goes on.
    if ((this.person === 'quiet' || this.pressed) && this.lead.length > LEAD_FRAMES) this.lead.shift();
  }

  private speech(speech: Speech): void {
    if (this.over || !this.model) return;
    if (this.onlyHeld) {
      if (speech === 'over' && this.once && this.person === 'speaking') {
        this.shut(OVER_MS);
        return;
      }
      // Any word is meant while the button is held, and only letting go ends it.
      if (speech !== 'began' || !this.pressed || this.person !== 'held') return;
      clearTimeout(this.unasked);
      this.model.note('noticed');
      this.listen();
      this.sure = true;
    } else if (speech === 'began') {
      this.model.note('noticed');
      if (this.atWork() && !this.stopped) this.person = 'held';
      else this.listen();
    } else if (speech === 'goesOn') {
      if (this.person !== 'held') return;
      this.model.note('stopped');
      this.stopped = true;
      this.sound?.stop();
      this.listen();
    } else this.spokeOut(OVER_MS);
    this.tellState();
  }

  /** @param ago see {@link shut} */
  private spokeOut(ago = 0): void {
    if (this.person === 'held') {
      this.person = 'quiet';
      this.model?.note('nod');
      // Not given to the model later either, as the beginning of the next words.
      this.lead = [];
      // Stopped by a press with no word in it: it goes on, unless it is not known yet whom earlier words were for.
      if (this.stopped && !this.asking) {
        this.stopped = false;
        this.sounds();
      }
      this.next();
      this.settled();
    } else if (this.person === 'speaking') {
      this.person = 'quiet';
      this.model?.speechEnd();
      this.spokeAt = performance.now() - ago;
      this.model?.note('spoke', Math.max(0, this.spokeAt - this.began));
      this.writesFor = Math.max(0, performance.now() - this.began - LONG_MS) * WRITES_IN;
      this.verdict = setTimeout(() => this.carryOn('noAnswer'), VERDICT_MS + this.writesFor);
    }
  }

  private atWork(): boolean {
    return this.unplayed > 0 || !!this.doing || this.steps.length > 0 || !!this.owed;
  }

  // The person's words go to the model, those before they were noticed included.
  private listen(): void {
    clearTimeout(this.verdict);
    clearTimeout(this.leaving);
    this.leaving = undefined;
    this.leavesOnceBegun = false;
    // The model gives up words it owed but had not begun, and says nothing of it.
    if (this.owed) this.cut = true;
    this.paid();
    this.since ??= 'said';
    this.person = 'speaking';
    this.ranOut = null;
    const before = this.unjudged.at(-1);
    if (before && (this.sure || this.forSure)) before.meant = true;
    this.asking = true;
    this.asked = '';
    this.meant = false;
    this.muted = false;
    this.sure = false;
    this.spokeAt = null;
    this.dropped = false;
    this.forSure = false;
    this.began = performance.now();
    const said: Utterance = { text: '' };
    this.utterances = [...this.utterances.slice(1 - MAX_UTTERANCES), said];
    this.unjudged.push({ said, meant: false });
    this.model?.speechStart();
    for (const pcm of this.lead.splice(0)) this.model?.hear(pcm);
  }

  private said(pcm: ArrayBuffer): void {
    this.begins();
    if (this.over) return;
    if (this.muted || this.left) {
      this.dropped = true;
      return;
    }
    // Sound that comes while the person still speaks is the rest of what the model was saying; after that it is the answer.
    const quiet = this.ranOut === null ? 0 : performance.now() - this.ranOut;
    if (quiet > GAP_MS && (this.inTurn || this.atWork())) this.model?.note(this.inTurn ? 'gap' : 'pause', quiet);
    this.ranOut = null;
    this.paid();
    if (this.asking && this.person !== 'speaking') this.spokenTo();
    if (this.spokeAt !== null) {
      this.model?.note('answered', performance.now() - this.spokeAt);
      this.spokeAt = null;
    }
    this.since ??= 'said';
    this.inTurn = true;
    this.unplayed++;
    const ends = SENTENCE_ENDS.test(this.written);
    this.write();
    this.sound?.play(pcm);
    void this.sound?.played().then(() => {
      this.unplayed--;
      if (ends && this.leaving !== undefined) {
        this.leaveNow();
        return;
      }
      if (this.unplayed > 0) return;
      this.ranOut = performance.now();
      this.tellState();
      this.settled();
    });
    this.tellState();
  }

  // The words appear when their sound begins: once all before it is played, or at once when nothing can be heard.
  private write(): void {
    const { written: text, anew } = this;
    if (!text) return;
    this.written = '';
    this.anew = false;
    // What it tells by itself is no reply.
    const to = this.since === 'answered' && !this.asking ? this.utterances.at(-1) : undefined;
    if (to) to.reply = (to.reply ?? '') + text;
    const show = () => this.caption({ ...this.captions, model: (anew ? '' : this.captions.model) + text });
    if (this.blocked || this.unplayed === 0) show();
    else void this.sound?.played().then((played) => { if (played) show(); });
  }

  // Its writing of what it heard may come after it began to answer, or after it said that it was not spoken to.
  private understood(text: string): void {
    const now = this.utterances.at(-1);
    if (now && (this.asking || this.meant)) now.text += text;
    if (this.asking) {
      this.asked += text;
      this.tellHearing({ unsure: joined(this.askedBefore(), this.asked), held: this.sure || this.forSure });
    } else if (this.meant && this.since === 'answered') this.caption({ ...this.captions, person: this.captions.person + text });
  }

  /** What they said before the last piece, when they went on before the model answered. */
  private askedBefore(): string {
    return this.unjudged.slice(0, -1).reduce((all, { said }) => joined(all, said.text), '');
  }

  // What people said to each other is never written down.
  private takeAway(pieces: { said: Utterance; meant: boolean }[]): void {
    const gone = new Set(pieces.filter((p) => !p.meant).map((p) => p.said));
    this.utterances = this.utterances.filter((u) => !gone.has(u));
    this.unjudged = this.unjudged.filter((p) => !gone.has(p.said));
  }

  private tellHearing(change: Partial<Hearing>): void {
    const { hearing: was } = this;
    this.hearing = { ...was, ...change };
    const isSame = was.unsure === this.hearing.unsure && was.held === this.hearing.held && was.before === this.hearing.before;
    if (!isSame && !this.over) this.options.onHearing?.(this.hearing);
  }

  private caption(captions: Captions): void {
    this.captions = captions;
    if (!this.over) this.options.onCaptions?.(captions);
  }

  private turnEnd(): void {
    if (this.left) {
      this.left = false;
      return;
    }
    if (this.leavesOnceBegun) {
      this.paid();
      this.leaveNow();
      return;
    }
    const { inTurn } = this;
    // The last words may come after their sound.
    if (inTurn && !this.muted) this.write();
    this.inTurn = false;
    this.anew = true;
    this.written = '';
    this.muted = false;
    if (this.asking) {
      // One that called carry_on is told here that it errs, when it does.
      if (this.person !== 'speaking') this.carryOn('notMeant', inTurn ? 'judged' : 'empty');
    } else if (!inTurn && this.owed) {
      // A turn with nothing in it. After a result that may be meant; asked to go on, it is not.
      if (this.owed.again > 0) this.askAgain();
      else this.paid();
      this.tellState();
    }
    this.settled();
  }

  private call(step: Step): void {
    if (this.over) return;
    this.begins();
    if (this.left) {
      this.model?.answerTool(step.id, step.name, NOT_DONE, 'silent');
      return;
    }
    this.since ??= 'said';
    this.inTurn = true;
    this.paid();
    if (step.name === CARRY_ON.name) {
      this.model?.answerTool(step.id, step.name, { ok: true }, 'silent');
      this.muted = true;
      // One that errs is told so once its turn is over.
      if (this.person === 'speaking') {
        // It has not heard the end of what is being said now: it speaks of what came before.
        this.takeAway(this.unjudged.slice(0, -1));
        this.tellHearing({ unsure: joined(this.askedBefore(), this.asked) });
      } else if (this.asking && !this.sure) this.carryOn('notMeant', 'judged');
      return;
    }
    // Asked for by what was said before, whomever the words being said now are for.
    if (this.person === 'speaking') this.unjudged.slice(0, -1).forEach((p) => { p.meant = true; });
    if (this.asking && this.person !== 'speaking') this.spokenTo();
    if (step.name === TURN_OFF.name) {
      this.goesOff = this.since === 'answered' && this.person !== 'speaking';
      this.model?.note('step', 0, { tool: step.name, outcome: this.goesOff ? 'ok' : 'not-offered' });
      this.model?.answerTool(step.id, step.name, this.goesOff ? GOES_OFF : STAYS_ON);
      this.owes(0);
      return;
    }
    if (this.options.runWords && this.options.isOfWords?.(step.name)) {
      void this.doWords(step);
      return;
    }
    this.steps.push(step);
    this.next();
  }

  private async doWords(step: Step): Promise<void> {
    this.ofWords.push(step);
    // What is being said now is not known to the model yet.
    const said = (this.person === 'speaking' ? this.utterances.slice(0, -1) : this.utterances).slice(-MAX_DICTATED);
    const began = performance.now();
    const done = await this.options.runWords!(step.args, said, () => step.given === 'back');
    this.ofWords = this.ofWords.filter((s) => s !== step);
    if (this.over) return;
    this.model?.note('step', performance.now() - began, { tool: step.name, outcome: outcomeOf(done) });
    if (step.given !== 'back') {
      const when = this.person === 'quiet' && !this.asking ? done.when : 'silent';
      this.model?.answerTool(step.id, step.name, done.result, when);
      if (when !== 'silent') this.owes(done.mustSpeak ? 1 : 0);
    }
    this.tellState();
    this.settled();
  }

  /** The model takes steps back: they are not begun, and it waits for no answer to them. */
  private cancelled(ids: string[]): void {
    this.steps.filter((s) => ids.includes(s.id)).forEach((s) => this.options.onGivenUp?.(s.name, s.args));
    this.steps = this.steps.filter((s) => !ids.includes(s.id));
    if (this.doing && ids.includes(this.doing.id)) this.doing.given = 'back';
    if (this.done && ids.includes(this.done.step.id)) this.done = null;
    for (const step of this.ofWords) if (ids.includes(step.id)) step.given = 'back';
  }

  private next(): void {
    if (this.over || this.doing || this.asking || this.person !== 'quiet') return;
    const step = this.steps.shift();
    if (!step) return;
    this.doing = step;
    const began = performance.now();
    const by = this.utterances.at(-1);
    this.tellState();
    void this.options.runTool(step.name, step.args, [...this.utterances]).then((came) => {
      this.doing = null;
      if (this.over) return;
      if (by && !came.looks && outcomeOf(came) === 'ok') (by.did ??= []).push(step.name);
      const times = step.given ? 0 : this.inVain(step.name, came);
      const done = times < SAME_AGAIN ? came
        : { result: { error: giveUp(step.name, times) }, outcome: 'repeated', mustSpeak: true, ...(times > SAME_AGAIN ? { when: 'silent' as const } : {}) };
      this.model?.note('step', performance.now() - began, { tool: step.name, outcome: outcomeOf(done) });
      // One already given up is answered at once: whom the new words are for changes nothing for it.
      if (this.asking && !step.given) this.done = { step, ...done };
      else this.answer(step, done);
      // An answer it goes on from only leads to the next call: it is told to speak instead.
      if (times > SAME_AGAIN && !step.given && !this.asking && this.steps.length === 0) this.haveSpeak(giveUp(step.name, times));
      this.next();
      this.tellState();
      this.settled();
    });
  }

  private inVain(name: string, done: Done): number {
    const outcome = outcomeOf(done);
    if (outcome === 'ok' || outcome === 'moved') {
      if (!done.looks) {
        this.vain.clear();
        return 0;
      }
    }
    const key = `${name} ${outcome} ${done.of ?? ''}`;
    const times = (this.vain.get(key) ?? 0) + 1;
    this.vain.set(key, times);
    return times;
  }

  // The model goes on from the answer to the last step only: it would speak once for each otherwise, or take up what was given up.
  private answer(step: Step, { result, when, mustSpeak }: Done): void {
    if (step.given === 'back') return;
    const silent = step.given || this.steps.length > 0 ? 'silent' : when;
    this.model?.answerTool(step.id, step.name, result, silent);
    if (silent !== 'silent') this.owes(mustSpeak ? 1 : 0);
  }

  private owes(again: number): void {
    this.paid();
    this.owed = { again, timer: setTimeout(() => this.askAgain(), REPLY_MS) };
  }

  private paid(): void {
    clearTimeout(this.owed?.timer);
    this.owed = null;
  }

  // A model that was given a result or asked to go on now and then says nothing at all, and nobody in the room would know why.
  private askAgain(): void {
    const again = (this.owed?.again ?? 0) + 1;
    this.left = false;
    this.paid();
    this.model?.note('lapsed');
    if (this.goesOff) {
      // It says no goodbye, and may not even end its turn.
      this.inTurn = false;
      this.settled();
      return;
    }
    if (this.leavesOnceBegun) {
      this.leaveNow();
      return;
    }
    if (again <= ASK_AGAIN) this.goOn(again);
    else this.since = 'nothing';
    this.tellState();
    this.settled();
  }

  private goOn(again: number): void {
    this.muted = false;
    this.model?.note('wentOn');
    // Its own idea of how far it got is ahead of what was heard: it writes faster than it speaks.
    const heard = this.captions.model.slice(-HEARD_CHARS);
    this.model?.tell(heard ? `${GO_ON} The last words of yours that were heard are: "${heard}"` : GO_ON);
    this.owes(again);
  }

  /** What somebody said was meant for the model: what it was saying and the steps it had not begun are given up. */
  private spokenTo(): void {
    this.model?.note('meant');
    this.sure = false;
    this.goesOff = false;
    this.vain.clear();
    this.since = 'answered';
    this.meant = true;
    this.options.onSpokenTo?.();
    this.caption({ person: this.asked, model: '' });
    this.tellHearing({ unsure: '', held: false, before: this.askedBefore() });
    this.anew = true;
    for (const step of this.steps.splice(0)) {
      this.model?.answerTool(step.id, step.name, NOT_DONE, 'silent');
      this.options.onGivenUp?.(step.name, step.args);
    }
    if (this.doing) this.doing.given ??= 'up';
    if (this.done) this.answer({ ...this.done.step, given: 'up' }, this.done);
    this.done = null;
    if (this.stopped) this.sound?.drop();
    this.release();
  }

  /** It was not: everything goes on. */
  private carryOn(what: 'notMeant' | 'noAnswer', why: Unanswered = this.dropped ? 'dropped' : this.asked ? 'heard' : 'silent'): void {
    this.model?.note(what, this.spokeAt === null ? 0 : performance.now() - this.spokeAt, { why });
    if (this.sure) {
      this.sure = false;
      this.forSure = true;
      this.muted = false;
      this.model?.tell(MEANT);
      this.dropped = false;
      clearTimeout(this.verdict);
      this.verdict = setTimeout(() => this.carryOn('noAnswer'), REPLY_MS + this.writesFor);
      return;
    }
    // Where something goes on, it shows by itself that the words changed nothing.
    const isMissed = !this.cut && !this.done && !this.atWork() && (why !== 'judged' || this.forSure);
    // An answer that comes late all the same is told of, with its time.
    if (!isMissed) this.spokeAt = null;
    const { cut, done } = this;
    this.done = null;
    this.takeAway(this.unjudged);
    this.tellHearing({ unsure: '', held: false });
    this.release();
    this.tellState();
    // The model goes on by itself from the answer to a step, but not from one that was given up.
    const goesOn = !!done || (!!this.doing && !this.doing.given) || this.steps.length > 0;
    if (done) this.answer(done.step, done);
    this.next();
    if (!cut || goesOn) {
      this.settled();
      if (isMissed) this.options.onUnanswered?.();
      return;
    }
    this.goesOnSoon = true;
    // What had already come is played first; then the model says the rest it gave up.
    void this.sound?.played().then((played) => {
      this.goesOnSoon = false;
      if (played && !this.over && !this.asking && !this.owed && this.unplayed === 0) this.goOn(1);
      else this.settled();
    });
  }

  private settled(): void {
    if (!this.idle) return;
    if (this.goesOff) {
      this.end('');
      return;
    }
    // What it was to leave has come to its end by itself; the next words are not to be left for it.
    clearTimeout(this.leaving);
    this.leaving = undefined;
    if (!this.since) return;
    const after = this.since;
    this.since = null;
    this.options.onIdle?.(after);
  }

  private release(): void {
    clearTimeout(this.verdict);
    this.asking = false;
    this.unjudged = [];
    this.stopped = this.pressed;
    this.cut = false;
    if (!this.pressed) this.sounds();
  }

  private tellState(): void {
    // Until the model is there it is still opening, whatever the microphone does.
    if (this.over || !this.model) return;
    this.options.onState(this.person === 'speaking' || this.pressed ? 'hearing' : this.asking ? 'thinking' : this.unplayed > 0 ? 'speaking'
      : this.atWork() ? 'thinking' : 'listening');
  }
}
