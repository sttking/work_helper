import { listDevices, onSound, openMicrophone, playThrough, soundChoice, tellInUse, type Side } from './devices';

// Keeps the voice on the microphone and the speaker that are meant: those picked, or the computer's default ones where nothing was picked
// or what was picked is gone. A device is changed under the talk, which goes on; one plugged in again is taken again.

/** Closed for so long, the microphone is given back, and the browser and the system no longer show it as in use. Sooner, opening it again
 * would keep the person waiting each time: a Bluetooth one can take a second or two. */
export const LET_GO_MS = 10 * 60_000;

const NO_DEVICES: Devices = { mics: [], speakers: [], defaults: { mic: '', speaker: '' } };

const HEARD_AS: MediaTrackConstraints = { echoCancellation: true, noiseSuppression: true, autoGainControl: true, channelCount: 1 };

export interface PatchEvents {
  /** The system took the microphone away, or gave it back. */
  onDeaf?: (deaf: boolean) => void;
  /** The device picked is gone or was not given, and the default one is used in its place. Once each time. */
  onLost?: (side: Side) => void;
  /** Another device is in use now. */
  onChanged: (side: Side) => void;
  /** True while the speaker is changed: the browser stops the sound for that moment by itself. */
  onSwitching: (switching: boolean) => void;
  /** True from when a microphone that was given back is opened until it hears again, or was not given. */
  onTaking?: (taking: boolean) => void;
  /** It was not given again: nothing is heard until it is opened once more. Told before `onTaking(false)`. */
  onRefused?: () => void;
  /** While true, a closed microphone is not given back. */
  keepsMic?: () => boolean;
}

type Devices = Awaited<ReturnType<typeof listDevices>>;

function letGo(mic: MediaStream): void {
  for (const track of mic.getTracks()) {
    track.onmute = track.onunmute = track.onended = null;
    track.stop();
  }
}

export class Patch {
  private closed = false;
  private muted = false;
  private node: AudioNode | null = null;
  private source: MediaStreamAudioSourceNode | null = null;
  private readonly lost: Record<Side, boolean> = { mic: false, speaker: false };
  /** The device meant when it was last settled: a picked one, or the default and which one that was. */
  private meant: Record<Side, string> = { mic: '', speaker: '' };
  private unfollow = () => {};
  private settled = Promise.resolve();
  private closedLong: ReturnType<typeof setTimeout> | undefined;
  private taking = false;

  /** @param mic null while it is given back */
  private constructor(private readonly context: AudioContext, private mic: MediaStream | null, private readonly events: PatchEvents) {}

  /** Takes the microphone. Rejects when the person or the browser does not give it. */
  static async open(context: AudioContext, events: PatchEvents): Promise<Patch> {
    const { stream, lost } = await openMicrophone(HEARD_AS);
    const patch = new Patch(context, stream, events);
    patch.listen();
    patch.tellLost('mic', lost);
    return patch;
  }

  /** What the microphone hears goes into `node` from now on, whichever microphone it is. */
  async into(node: AudioNode): Promise<void> {
    this.node = node;
    this.connect();
    const { defaults } = await listDevices().catch(() => NO_DEVICES);
    if (this.closed) return;
    const { mic } = soundChoice();
    this.meant = { mic: mic && !this.lost.mic ? mic : `default ${defaults.mic}`, speaker: `default ${defaults.speaker}` };
    let picked = { mic, speaker: '' };
    const follow = () => {
      const now = soundChoice();
      const same = now.mic === picked.mic && now.speaker === picked.speaker;
      picked = now;
      if (!same) this.settle();
    };
    follow();
    const devices = navigator.mediaDevices;
    const settle = () => this.settle();
    const unfollow = onSound(follow);
    devices.addEventListener?.('devicechange', settle);
    this.unfollow = () => {
      unfollow();
      devices.removeEventListener?.('devicechange', settle);
    };
  }

  mute(muted: boolean): void {
    this.muted = muted;
    this.mic?.getTracks().forEach((track) => { track.enabled = !muted; });
    if (!muted) {
      clearTimeout(this.closedLong);
      this.closedLong = undefined;
      if (!this.mic) this.takeAgain();
    } else if (this.mic) this.closedLong ??= setTimeout(() => this.giveBack(), LET_GO_MS);
  }

  close(): void {
    this.closed = true;
    clearTimeout(this.closedLong);
    this.unfollow();
    if (this.mic) letGo(this.mic);
    tellInUse(null);
  }

  private giveBack(): void {
    this.closedLong = undefined;
    if (!this.mic) return;
    if (this.events.keepsMic?.()) {
      this.mute(true);
      return;
    }
    this.source?.disconnect();
    this.source = null;
    letGo(this.mic);
    this.mic = null;
    tellInUse({ mic: '' });
    this.events.onDeaf?.(false);
  }

  private takeAgain(): void {
    if (this.taking || this.closed) return;
    this.taking = true;
    this.events.onTaking?.(true);
    this.settled = this.settled.then(() => this.take()).catch(() => undefined);
  }

  private async take(): Promise<void> {
    if (this.closed) return;
    const given = await openMicrophone(HEARD_AS).catch(() => null);
    if (this.closed) {
      if (given) letGo(given.stream);
      return;
    }
    this.taking = false;
    if (!given) {
      this.events.onRefused?.();
      this.events.onTaking?.(false);
      return;
    }
    this.mic = given.stream;
    this.listen();
    this.connect();
    // Closed again meanwhile, it stays closed, and its time begins anew.
    this.mute(this.muted);
    this.events.onDeaf?.(false);
    this.tellLost('mic', given.lost);
    this.events.onTaking?.(false);
    // What was plugged in or out meanwhile was not looked at.
    const devices = await listDevices().catch(() => NO_DEVICES);
    if (this.closed) return;
    const { meant } = this.micMeant(devices);
    if (meant !== this.meant.mic) {
      this.meant.mic = meant;
      this.events.onChanged('mic');
    }
    await this.settleSpeaker(devices);
  }

  // One change after the other, each by what is picked and there when its turn comes.
  private settle(): void {
    this.settled = this.settled.then(async () => {
      const devices = await listDevices();
      if (!this.closed) await this.settleSpeaker(devices).catch(() => undefined);
      if (!this.closed) await this.settleMic(devices).catch(() => undefined);
    }).catch(() => undefined);
  }

  private micMeant({ mics, defaults }: Devices): { picked: string; isThere: boolean; meant: string } {
    const picked = soundChoice().mic;
    const isThere = mics.some((d) => d.id === picked);
    return { picked, isThere, meant: isThere ? picked : `default ${defaults.mic}` };
  }

  private async settleMic(devices: Devices): Promise<void> {
    const before = this.mic;
    // Given back, no change of device takes it: only the person who opens it does.
    if (!before) return;
    const { picked, isThere, meant } = this.micMeant(devices);
    if (meant !== this.meant.mic || before.getAudioTracks().every((track) => track.readyState === 'ended')) {
      const { stream, lost } = await openMicrophone(HEARD_AS);
      // Its time may have run out while the other one was opened.
      if (this.closed || this.mic !== before) {
        letGo(stream);
        return;
      }
      this.mic = stream;
      this.meant.mic = meant;
      this.listen();
      this.connect();
      letGo(before);
      this.events.onDeaf?.(false);
      this.events.onChanged('mic');
      this.tellLost('mic', lost);
    } else if (!isThere) this.tellLost('mic', picked !== '');
  }

  private async settleSpeaker({ speakers, defaults }: Devices): Promise<void> {
    // Without the microphone a browser may name no device to the page. That does not mean that the speaker is gone.
    if (!this.mic && speakers.length === 0) return;
    const picked = soundChoice().speaker;
    const isThere = speakers.some((d) => d.id === picked);
    const meant = isThere ? picked : `default ${defaults.speaker}`;
    let refused = false;
    if (meant !== this.meant.speaker) {
      this.events.onSwitching(true);
      try {
        await playThrough(this.context, isThere ? picked : '').catch(() => {
          refused = true;
          return playThrough(this.context, '');
        });
      } finally {
        this.events.onSwitching(false);
      }
      this.meant.speaker = meant;
      this.events.onChanged('speaker');
      this.tellLost('speaker', refused || (picked !== '' && !isThere));
    } else if (!isThere) this.tellLost('speaker', picked !== '');
  }

  private connect(): void {
    if (!this.node || !this.mic) return;
    this.source?.disconnect();
    this.source = this.context.createMediaStreamSource(this.mic);
    this.source.connect(this.node);
  }

  private listen(): void {
    const tracks = this.mic?.getAudioTracks() ?? [];
    for (const track of tracks) {
      track.enabled = !this.muted;
      track.onmute = () => this.events.onDeaf?.(true);
      track.onunmute = () => this.events.onDeaf?.(false);
      track.onended = () => {
        this.events.onDeaf?.(true);
        this.settle();
      };
    }
    tellInUse({ mic: tracks[0]?.label ?? '' });
  }

  private tellLost(side: Side, lost: boolean): void {
    const isNew = lost && !this.lost[side];
    this.lost[side] = lost;
    tellInUse({ lost: { ...this.lost } });
    if (isNew) this.events.onLost?.(side);
  }
}
