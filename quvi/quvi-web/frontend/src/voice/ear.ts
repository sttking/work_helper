import { EchoGuard, HOP } from './echoGuard';
import { FRAME, SpeechDetector } from './speechDetector';

/**
 * What the ear says of the person's voice: it began (`began`), it is a voice for sure and not a noise (`goesOn`), it was over
 * (`over`). Never what was said, nor to whom.
 */
export type Speech = 'began' | 'goesOn' | 'over';

const BEGINS = 0.5;
const STAYS = 0.35;
/** Frames of {@link FRAME} samples, 32 ms each. */
const BEGIN_FRAMES = 2;
/** So many likely frames are a voice for sure, however short the word: 0.16 s. Measured in #12850: one word ("wait", "no", "stop")
 * holds 8 to 17 of them and so does a nod ("yes", "I see"), so only the model can tell these two apart; an echo the guard knows holds
 * 4 at most. */
const SURE_FRAMES = 5;
/** The same while the guard has not learned the echo yet: until then the voice's own first words hold up to 16. */
const SURE_UNLEARNED = 22;
const OVER_FRAMES = 16;
/** Speech has been quiet for so long when it is told to be over. */
export const OVER_MS = (OVER_FRAMES * FRAME) / 16;
/** The share of bands that must hold more than the echo of what is being played; measured in q-platform#12344. */
const OWN_BANDS = 0.2;

/** Whether speech began, goes on or is over, from one likelihood for each frame. */
export class Turns {
  private speaking = false;
  private wentOn = false;
  private voiced = 0;
  private quiet = 0;

  /** Whatever comes next begins anew; what was going on is over. */
  anew(): Speech | null {
    const was = this.speaking;
    this.speaking = false;
    this.voiced = 0;
    return was ? 'over' : null;
  }

  /** @param knowsRoom what the speaker plays is known by its echo already */
  next(likelihood: number, knowsRoom = true): Speech | null {
    if (!this.speaking) {
      this.voiced = likelihood >= BEGINS ? this.voiced + 1 : 0;
      if (this.voiced < BEGIN_FRAMES) return null;
      this.speaking = true;
      this.wentOn = false;
      this.quiet = 0;
      return 'began';
    }
    if (likelihood >= STAYS) {
      this.quiet = 0;
      if (likelihood >= BEGINS) this.voiced++;
      if (this.wentOn || this.voiced < (knowsRoom ? SURE_FRAMES : SURE_UNLEARNED)) return null;
      this.wentOn = true;
      return 'goesOn';
    }
    if (++this.quiet < OVER_FRAMES) return null;
    this.speaking = false;
    this.voiced = 0;
    return 'over';
  }
}

export class Ear {
  private readonly guard = new EchoGuard();
  private readonly detector: SpeechDetector;
  private readonly turns = new Turns();
  private own = 0;

  constructor(weights: ArrayBuffer) {
    this.detector = new SpeechDetector(weights);
  }

  /** The microphone was closed until now: speech from before is not taken for the beginning of what comes. */
  anew(): Speech | null {
    return this.turns.anew();
  }

  /** Another microphone or speaker: what was learned of how the sound comes back holds no more. */
  otherRoom(): void {
    this.guard.forget();
  }

  /** @param heard the next {@link FRAME} samples of the microphone at 16 kHz, @param played what went out in the same time */
  next(heard: Float32Array, played: Float32Array): Speech | null {
    const sound = new Float32Array(FRAME);
    let own = 0;
    for (let at = 0; at < FRAME; at += HOP) {
      const step = this.guard.step(heard.subarray(at, at + HOP), played.subarray(at, at + HOP));
      sound.set(step.sound, at);
      own += (step.own * HOP) / FRAME;
    }
    this.own = 0.6 * this.own + 0.4 * own;
    const likelihood = this.detector.next(sound);
    return this.turns.next(this.own >= OWN_BANDS ? likelihood : 0, this.guard.knowsRoom);
  }
}
