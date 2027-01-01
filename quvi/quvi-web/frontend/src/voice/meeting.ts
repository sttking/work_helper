import { openMic, type Mic } from '../desktop/dictationMic';
import { BREATH, loudness, PieceCutter, RATE, wav, type Sounding } from '../desktop/dictationPieces';
import { DictationRefused, transcribe } from '../desktop/transcribe';
import { t } from '../i18n';
import { Kept } from './kept';
import { openPcSound, type PcSound } from './pcSound';
import { openPictures, type Pictures } from './pictures';
import type { OwnChat } from './ownChat';
import type { Line } from './said';

// A meeting is listened to and written down, whoever speaks and to whomever. It has the microphone for itself, so that it goes on when the
// voice's connection ends. What was written stands in the conversation piece by piece: a page that goes takes at most the last piece along.

/** What stays in this browser of a meeting that is not over: where its words stand, and none of them. */
export interface MeetingRecord {
  /** What the person asked of the minutes, in their words; empty when they did not. */
  about: string;
  /** The last things said to the voice when it was asked for, as they were heard. */
  said?: string[];
  /** Begun by the button, without a word: nobody in the room heard that it is written down. */
  byButton?: boolean;
  began: number;
  /** What was heard until then is written down. */
  until: number;
  /** The rows its words stand in, oldest first. */
  rows: { at: string; id: string }[];
  /** The conversation it was asked for in, for a record that has no row yet; none when nobody named one. */
  into?: string;
  /** Nothing of it is left unsaid: its last words stand there, or a mark that they are missing. */
  whole?: boolean;
}

export interface MeetingState {
  /** The microphone gives nothing now. */
  deaf: boolean;
  /** Pieces heard and not written down yet. */
  waiting: number;
  /** A piece could not be written down or kept so far, and is tried again. */
  failing: boolean;
  /** What other programs play is written down too. */
  pc: boolean;
  /** Pictures kept of the meeting's window; null while none are taken. */
  pictures: number | null;
}

export interface MeetingOptions {
  /** The conversation a meeting that begins now was asked for in. */
  into?: string;
  /** See {@link MeetingRecord.byButton}. One that goes on keeps what its record says. */
  byButton?: boolean;
  conversation: () => Promise<string>;
  own: Pick<OwnChat, 'left'>;
  /** What was just written down, as it comes. */
  onWords: (text: string) => void;
  onState: (state: MeetingState) => void;
  /** Puts a picture beside the words, and gives the name it has there. */
  keepPicture: (conversation: string, picture: Blob, at: number) => Promise<string>;
}

const RECORD = 'quring.voice.meeting';
const LOCK = 'quring.voice.meeting';
const RETRY_MS = 10_000;
/** The microphone has given nothing for so long: the computer slept, or something took it. */
const LOST_MS = 5_000;
/** Below this in all of a piece nobody spoke near the microphone; a model given silence makes words up. */
const SILENT = 0.002;
const SOUNDING = RATE / 10;
/** So long the end waits while none of the pieces left can be written down; each one that is starts it anew. */
const LAST_MS = 60_000;
/**
 * A piece is given up once it has failed so many times with the next one tried written down: failures alone do not tell a piece nobody can
 * write down from a server that is away.
 */
const TRIES = 3;
/** So long something must have sounded before its missing words are a loss: a cough or a cup is shorter. */
const TOLD_MS = 1_000;
/** Letters written down for each second that sounded; people say about five in Korean and more in English. Fewer than this is a loss. */
const LETTERS = 2;

/** One that had begun and was not ended, also when none of its words were kept yet. */
export function unfinished(): MeetingRecord | null {
  try {
    const record = JSON.parse(localStorage.getItem(RECORD) ?? 'null') as MeetingRecord | null;
    return record && Array.isArray(record.rows) ? record : null;
  } catch {
    return null;
  }
}

/** From now on its end needs no mark, also when it is handed over later or by another page. */
export function markWhole(record: MeetingRecord): void {
  record.whole = true;
  localStorage.setItem(RECORD, JSON.stringify(record));
}

export function forget(): void {
  localStorage.removeItem(RECORD);
}

/** Whether another page of this browser is writing a meeting down now. */
export async function isElsewhere(): Promise<boolean> {
  const locks = await navigator.locks?.query();
  return locks?.held?.some(({ name }) => name === LOCK) ?? false;
}

function isSilent(sound: Int16Array): boolean {
  for (let at = 0; at < sound.length; at += SOUNDING) if (loudness(sound.subarray(at, at + SOUNDING)) > SILENT) return false;
  return true;
}

function isShort(text: string, { sounding = 0 }: Heard): boolean {
  return sounding >= TOLD_MS && (text.match(/[\p{L}\p{N}]/gu)?.length ?? 0) < (sounding / 1000) * LETTERS;
}

/** `sound` is null for a time in which nothing could be heard. */
interface Heard { by: 'room' | 'far'; sound: Int16Array | null; at: number; ms: number; /** How much of it was not silence. */ sounding?: number }

interface Piece extends Heard {
  /** Its words once they are written down, null when they never can be. */
  text?: string | null;
  /** It sounded, and it was written down with too few words for that, or none. */
  short?: string;
  failed: number;
  /** How often a later piece was written down right after this one had failed. */
  passed: number;
}

/** One of the sounds that are written down, cut into pieces of its own: two people who speak at once are both heard. */
class Source {
  private began: number | null = null;
  lastSample: number | null = null;
  private readonly cutter = new PieceCutter((sound, sounding) => this.cut(sound, sounding), BREATH);

  constructor(private readonly by: Heard['by'], private readonly onPiece: (piece: Heard) => void) {}

  /** When the sound that is held for the next piece began. */
  get from(): number | null {
    return this.began === null ? null : this.began + this.cutter.from;
  }

  hear(sound: Int16Array): void {
    const now = Date.now();
    const began = now - (sound.length / RATE) * 1000;
    if (this.lastSample !== null && began - this.lastSample > LOST_MS) {
      const at = this.lastSample;
      this.end();
      if (this.by === 'room') this.onPiece({ by: this.by, sound: null, at, ms: began - at });
    }
    this.began ??= began;
    this.lastSample = now;
    this.cutter.push(sound);
  }

  end(): void {
    this.cutter.end();
    this.began = null;
  }

  private cut(sound: Int16Array, sounding: Sounding): void {
    if (isSilent(sound)) return;
    this.onPiece({ by: this.by, sound, at: (this.began ?? Date.now()) + sounding.from, ms: sounding.span, sounding: sounding.ms });
  }
}

export class Meeting {
  private mic: Mic | null = null;
  private taken: object | null = null;
  private opening = false;
  private over = false;
  private heardLast = Date.now();
  private readonly room = new Source('room', (piece) => this.add(piece));
  private far: Source | null = null;
  private pc: PcSound | null = null;
  private ownVoice = false;
  private pictures: Pictures | null = null;
  private pictured = 0;
  private pieces: Piece[] = [];
  /** The mark that stands last in the record, while nothing was written down since. */
  private unwritten: { line: Line; ms: number } | null = null;
  private writing: Promise<void> | null = null;
  private failing = false;
  private failedLast: Piece | null = null;
  private hurried = false;
  private late: ReturnType<typeof setTimeout> | undefined;
  private wake: (() => void) | undefined;
  private awake: WakeLockSentinel | undefined;
  private readonly aborted = new AbortController();
  private readonly timer: ReturnType<typeof setInterval>;
  private readonly kept: Kept;
  private unlock: () => void = () => undefined;

  private constructor(readonly record: MeetingRecord, private readonly options: MeetingOptions) {
    this.kept = new Kept({
      conversation: options.conversation,
      gone: (id) => options.own.left(id),
      onKept: (at, id) => {
        if (record.rows.some((row) => row.id === id)) return;
        record.rows.push({ at, id });
        this.remember();
      },
    });
    this.timer = setInterval(() => void this.watch(), LOST_MS);
    document.addEventListener('visibilitychange', this.seen);
  }

  /** Begins one, or goes on with one that was cut off. Rejects when the microphone is not given. */
  static async open(from: MeetingRecord | string, options: MeetingOptions): Promise<Meeting> {
    const meeting = new Meeting(typeof from === 'string'
      ? { about: from, ...(options.byButton ? { byButton: true } : {}), began: Date.now(), until: Date.now(), rows: [], into: options.into } : from, options);
    try {
      await meeting.listen();
    } catch (e) {
      meeting.drop();
      throw e;
    }
    meeting.room.lastSample ??= Date.now();
    meeting.record.whole = false;
    if (typeof from !== 'string') meeting.gap(from.until, Date.now() - from.until);
    meeting.remember();
    // Held for as long as the page stands: another page sees by it that the meeting is not cut off.
    void navigator.locks?.request(LOCK, () => new Promise<void>((resolve) => { meeting.unlock = resolve; if (meeting.over) resolve(); }));
    void meeting.stayAwake();
    return meeting;
  }

  /** Listens no more, and resolves once all that was heard stands in the conversation. False when some of it does not yet: call it again. */
  async end(): Promise<boolean> {
    if (!this.over) {
      this.over = true;
      clearInterval(this.timer);
      await this.mic?.stop();
      this.room.end();
      const { lastSample } = this.room;
      if (lastSample !== null && Date.now() - lastSample > LOST_MS) this.gap(lastSample, Date.now() - lastSample);
      this.leavePc();
      this.leavePictures();
      this.letGo();
    }
    this.hurried = true;
    this.wake?.();
    this.waitForLast();
    await this.write();
    clearTimeout(this.late);
    await this.kept.save();
    if (!this.kept.isWhole) return false;
    markWhole(this.record);
    return true;
  }

  /** The words come a moment after the meeting began: what was said is written down later than it is understood. */
  askedWith(said: string[]): void {
    this.record.said = said;
    if (!this.over) this.remember();
  }

  private waitForLast(): void {
    clearTimeout(this.late);
    this.late = setTimeout(() => this.aborted.abort(), LAST_MS);
  }

  /** The page goes: what is written is kept, and the record stays for the next page. */
  leave(): void {
    void this.kept.save(true);
    this.drop();
  }

  private drop(): void {
    this.over = true;
    clearInterval(this.timer);
    this.aborted.abort();
    this.mic?.drop();
    this.leavePc();
    this.leavePictures();
    this.letGo();
  }

  private letGo(): void {
    document.removeEventListener('visibilitychange', this.seen);
    void this.awake?.release().catch(() => undefined);
    this.unlock();
  }

  // A phone or a laptop that turns its screen off stops the page, and the microphone with it.
  private async stayAwake(): Promise<void> {
    if (this.over || document.visibilityState !== 'visible') return;
    this.awake = await navigator.wakeLock?.request('screen').catch(() => undefined);
    if (this.over) void this.awake?.release().catch(() => undefined);
  }

  private readonly seen = () => {
    if (document.visibilityState === 'hidden') void this.kept.save(true);
    else void this.stayAwake();
  };

  private async listen(): Promise<void> {
    this.opening = true;
    try {
      const taken = {};
      // Of two microphones, while one takes the place of the other, one is heard.
      const mic = await openMic((sound) => { if (this.taken === taken) this.hear(sound); }, () => { this.heardLast = 0; void this.watch(); },
        // A browser that does not know the word cancels what it plays itself, as it does without.
        this.pc ? { echoCancellation: 'all' } as unknown as MediaTrackConstraints : {});
      if (this.over) mic.drop();
      this.mic = mic;
      this.taken = taken;
      this.heardLast = Date.now();
    } finally {
      this.opening = false;
    }
  }

  private remember(): void {
    this.record.until = this.pieces[0]?.at ?? this.room.from ?? this.record.until;
    localStorage.setItem(RECORD, JSON.stringify(this.record));
  }

  private async watch(): Promise<void> {
    // Until the microphone is given nothing has begun, and a record left then would be offered as one that has stopped.
    if (this.over || !this.taken) return;
    this.remember();
    if (this.opening || Date.now() - this.heardLast < LOST_MS) return;
    this.tell();
    this.mic?.drop();
    this.mic = null;
    // Tried again at the next look.
    await this.listen().catch(() => undefined);
  }

  private hear(sound: Int16Array): void {
    const wasLost = Date.now() - this.heardLast >= LOST_MS;
    this.heardLast = Date.now();
    this.room.hear(sound);
    if (wasLost) this.tell();
  }

  /**
   * Writes down what other programs play as well. Call it in the press itself. Rejects when the person gives nothing.
   *
   * @param onEnded it stopped by itself: the person ended the sharing, or the tab was closed
   */
  async hearPc(onEnded: () => void): Promise<void> {
    const far = new Source('far', (piece) => this.add(piece));
    const ended = () => {
      this.leavePc();
      onEnded();
    };
    const pc = await openPcSound((sound) => {
      if (this.far !== far) return;
      // Silence in its place, so that the times stay right.
      far.hear(this.ownVoice && pc.hasOwn ? new Int16Array(sound.length) : sound);
    }, ended);
    if (this.over || this.pc) {
      pc.drop();
      return;
    }
    this.pc = pc;
    this.far = far;
    this.tell();
    // With loudspeakers the microphone hears the others too, and they would stand in the record twice.
    await this.retake();
  }

  /**
   * Keeps a picture of the meeting's window each time it shows something else. Call it in the press itself. Rejects when the person picks none.
   *
   * @param onEnded it stopped by itself: the window was closed (`failed` null), or a picture could not be kept
   */
  async takePictures(onEnded: (failed: unknown) => void): Promise<void> {
    const end = (failed: unknown) => {
      this.leavePictures();
      onEnded(failed);
    };
    const taken = await openPictures(async (picture, at) => {
      try {
        const name = await this.options.keepPicture(await this.options.conversation(), picture, at);
        this.pictured++;
        return name;
      } catch (e) {
        // What is refused once is refused each time, and a line that names no file helps nobody.
        end(e);
        return null;
      }
    }, (name, at) => { if (!this.over) this.kept.put({ by: 'picture', text: name, at }); this.tell(); }, () => end(null));
    if (this.over || this.pictures) {
      taken.stop();
      return;
    }
    this.pictures = taken;
    this.tell();
  }

  leavePictures(): void {
    this.pictures?.stop();
    this.pictures = null;
    if (!this.over) this.tell();
  }

  /** The voice speaks now, or no longer does. */
  speaksItself(now: boolean): void {
    this.ownVoice = now;
  }

  private leavePc(): void {
    this.pc?.drop();
    this.pc = null;
    this.far?.end();
    this.far = null;
    if (!this.over) this.tell();
  }

  private async retake(): Promise<void> {
    if (this.over || this.opening) return;
    const before = this.mic;
    await this.listen().then(() => before?.drop(), () => undefined);
  }

  private add(heard: Heard): void {
    this.pieces.push({ ...heard, ...(heard.sound ? {} : { text: null }), failed: 0, passed: 0 });
    void this.write();
  }

  private gap(at: number, ms: number): void {
    this.add({ by: 'room', sound: null, at, ms });
  }

  /** Something sounded and has no words. What follows it without words either is the same mark, so that a noisy room does not fill the record. */
  private putUnwritten({ at, sounding = 0 }: Piece): void {
    this.unwritten ??= { line: { by: 'gap', text: '', at }, ms: 0 };
    this.unwritten.ms += sounding;
    this.unwritten.line.text = t('voice.meeting.unwritten', { seconds: Math.round(this.unwritten.ms / 1000) });
    this.kept.put(this.unwritten.line);
  }

  private putGap({ at, ms }: Piece): void {
    this.unwritten = null;
    this.kept.put({ by: 'gap', text: t('voice.meeting.gap', { seconds: Math.max(1, Math.round(ms / 1000)) }), at });
  }

  private write(): Promise<void> {
    this.writing ??= this.writeAll().finally(() => { this.writing = null; });
    return this.writing;
  }

  // One after the other: the words stand in the order they were said.
  private async writeAll(): Promise<void> {
    while (this.pieces.length > 0) {
      const [first] = this.pieces;
      if (first.text !== undefined) {
        this.pieces.shift();
        if (first.text === null) this.putGap(first);
        else if (first.text) {
          this.unwritten = null;
          this.kept.put({ by: first.by, text: first.text, at: first.at });
          if (!this.over) this.options.onWords(first.text);
        }
        if (first.text !== null && first.short !== undefined) this.putUnwritten(first);
        continue;
      }
      this.tell();
      const piece = this.next(first);
      try {
        if (this.aborted.signal.aborted) throw new DictationRefused('', true);
        const text = await transcribe(wav(piece.sound!), this.aborted.signal, true);
        this.failing = false;
        // The model leaves words out without a sign. Asked once more, it may have them.
        if (piece.short === undefined && isShort(text, piece)) {
          piece.short = text;
          this.settled();
          continue;
        }
        piece.text = piece.short !== undefined && piece.short.length > text.length ? piece.short : text;
        if (!isShort(piece.text, piece)) piece.short = undefined;
        this.settled();
        this.failedLast = null;
        if (piece !== first && ++first.passed >= TRIES) first.text = first.short || null;
      } catch (e) {
        piece.failed++;
        this.failedLast = piece;
        if (this.aborted.signal.aborted || (e instanceof DictationRefused && e.final)) {
          piece.text = piece.short || null;
          this.settled();
          continue;
        }
        this.failing = true;
        this.tell();
        await new Promise<void>((resolve) => {
          this.wake = resolve;
          setTimeout(resolve, this.hurried ? 1_000 : RETRY_MS);
        });
      }
    }
    this.failing = false;
    this.tell();
  }

  /** The first piece, or, when that one has just failed, the one after it that has failed least. */
  private next(first: Piece): Piece {
    const others = this.failedLast === first ? this.pieces.filter((piece) => piece !== first && piece.text === undefined) : [];
    return others.length === 0 ? first : others.reduce((least, piece) => (piece.failed < least.failed ? piece : least));
  }

  private settled(): void {
    if (this.hurried && !this.aborted.signal.aborted) this.waitForLast();
  }

  private tell(): void {
    this.options.onState({ deaf: !this.over && Date.now() - this.heardLast >= LOST_MS, waiting: this.pieces.length, failing: this.failing, pc: this.pc !== null, pictures: this.pictures ? this.pictured : null });
  }
}
