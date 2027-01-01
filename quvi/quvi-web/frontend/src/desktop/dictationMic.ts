import { openMicrophone } from '../voice/devices';
import workletUrl from './dictationMic.worklet.js?url&no-inline';
import { RATE, To16k } from './dictationPieces';

/** The microphone was not given — by the person or by the device. */
export class MicDenied extends Error {}

export interface Mic {
  /** Gives the last of the sound to `onSound`, then lets the microphone go. */
  stop: () => Promise<void>;
  /** Lets the microphone go at once. */
  drop: () => void;
}

type FromWorklet = { sound: Float32Array; last?: boolean };

/** How long the audio thread may take to hand over its last few milliseconds. */
const LAST_MS = 500;

/**
 * Takes the microphone and hands over what it hears at {@link RATE}, sample after sample. Call it in the press itself: a browser starts
 * no sound without one.
 *
 * @param onEnded the device went away by itself (unplugged, taken by a call)
 * @throws MicDenied when the microphone is not given; anything else when this browser cannot listen to it
 */
export async function openMic(onSound: (sound: Int16Array) => void, onEnded: () => void, options: MediaTrackConstraints = {}): Promise<Mic> {
  return listenTo(async () => {
    try {
      return (await openMicrophone(options)).stream;
    } catch (e) {
      throw new MicDenied(String(e));
    }
  }, onSound, onEnded);
}

/** The same with another sound than the microphone's. Of what `take` gives, the first track of sound is heard, and all are stopped at the end. */
export async function listenTo(take: () => Promise<MediaStream>, onSound: (sound: Int16Array) => void, onEnded: () => void): Promise<Mic> {
  // The device's own rate: Firefox connects no microphone to a context of another rate.
  // 'playback' asks for the large buffer: nobody hears a delay here, and a busy computer loses less of what is said.
  const context = new AudioContext({ latencyHint: 'playback' });
  let stream: MediaStream | undefined;
  const drop = () => {
    stream?.getTracks().forEach((track) => { track.onended = null; track.stop(); });
    context.close().catch(() => undefined);
  };
  try {
    stream = await take();
    await context.audioWorklet.addModule(workletUrl);
    const node = new AudioWorkletNode(context, 'quring-dictation-mic',
      { numberOfInputs: 1, numberOfOutputs: 1, outputChannelCount: [1], channelCount: 1, channelCountMode: 'explicit' });
    const to16k = new To16k(context.sampleRate);
    let handedOver: (() => void) | undefined;
    node.port.onmessage = ({ data }: MessageEvent<FromWorklet>) => {
      onSound(to16k.push(data.sound));
      if (data.last) handedOver?.();
    };
    stream.getTracks().forEach((track) => { track.onended = onEnded; });
    // Its output is silence; it is connected because a browser may run only what leads to the speaker.
    context.createMediaStreamSource(stream).connect(node).connect(context.destination);
    await context.resume();
    return {
      stop: async () => {
        await new Promise<void>((resolve) => {
          handedOver = resolve;
          setTimeout(resolve, LAST_MS);
          node.port.postMessage('last');
        });
        node.port.onmessage = null;
        drop();
      },
      drop: () => { node.port.onmessage = null; drop(); },
    };
  } catch (e) {
    drop();
    throw e;
  }
}

