import { listenTo, type Mic } from '../desktop/dictationMic';

// What the others in a video call say comes out of another program, and with earphones on the microphone hears nothing of it. The desktop
// app gives the sound of the whole PC; a browser gives that of a tab the person picks, and of the whole PC on some systems.

export type PcSource = 'pc' | 'tab';

export const pcSource = (): PcSource | null => {
  const native = (window as { quringNative?: { pcSound?: boolean } }).quringNative;
  if (native) return native.pcSound ? 'pc' : null;
  // Phones have no such thing.
  return typeof navigator.mediaDevices?.getDisplayMedia === 'function' && window.matchMedia?.('(pointer: fine)').matches ? 'tab' : null;
};

/** What was picked gives no sound. */
export class NoSound extends Error {}

export interface PcSound extends Mic {
  /** The voice's own words are in it, so what comes while the voice speaks is to be left out. */
  hasOwn: boolean;
}

/** Call it in the press itself. Rejects when the person gives nothing. */
export async function openPcSound(onSound: (sound: Int16Array) => void, onEnded: () => void): Promise<PcSound> {
  let hasOwn = true;
  const mic = await listenTo(async () => {
    const audio = { echoCancellation: false, noiseSuppression: false, autoGainControl: false, restrictOwnAudio: true, suppressLocalAudioPlayback: false };
    const stream = await navigator.mediaDevices.getDisplayMedia({ video: true, audio, systemAudio: 'include', selfBrowserSurface: 'exclude' } as DisplayMediaStreamOptions);
    // Only the sound is wanted; nothing of the picture is looked at.
    stream.getVideoTracks().forEach((track) => track.stop());
    const [track] = stream.getAudioTracks();
    // macOS gives a track that has ended already when the person refused the sound.
    if (!track || track.readyState === 'ended') {
      track?.stop();
      throw new NoSound();
    }
    hasOwn = (track.getSettings() as { restrictOwnAudio?: boolean }).restrictOwnAudio !== true;
    return stream;
  }, onSound, onEnded);
  return { ...mic, hasOwn };
}
