import { Scenes, HIGH, WIDE } from './scenes';

// The window of a meeting, looked at every other moment, of which a picture is kept only when it shows something else. The person picks the
// window, and nothing but it is seen.

const LOOK_MS = 2_000;
const MAX_WIDTH = 1_600;
const QUALITY = 0.8;

export const canPicture = (): boolean => {
  const native = (window as { quringNative?: { windowPicture?: boolean } }).quringNative;
  if (native) return native.windowPicture === true;
  return typeof navigator.mediaDevices?.getDisplayMedia === 'function' && window.matchMedia?.('(pointer: fine)').matches === true;
};

export interface Pictures { stop: () => void }

/**
 * Call it in the press itself. Rejects when the person picks nothing.
 *
 * @param keep gives the picture its name once it is kept, null when it could not be
 * @param onScene the window shows that picture from now on
 */
export async function openPictures(keep: (picture: Blob, at: number) => Promise<string | null>, onScene: (name: string, at: number) => void, onEnded: () => void): Promise<Pictures> {
  const stream = await navigator.mediaDevices.getDisplayMedia({ video: { frameRate: 2 }, audio: false, selfBrowserSurface: 'exclude' } as DisplayMediaStreamOptions);
  const [track] = stream.getVideoTracks();
  const video = document.createElement('video');
  video.muted = true;
  video.srcObject = stream;
  const small = Object.assign(document.createElement('canvas'), { width: WIDE, height: HIGH }).getContext('2d', { willReadFrequently: true });
  const scenes = new Scenes();
  let busy = false;
  const look = async () => {
    // A window that is minimised gives no picture.
    if (busy || !small || video.videoWidth === 0 || track.muted) return;
    busy = true;
    try {
      const at = Date.now();
      // Of a coarser reduction only some of the lines of a text are left, and which ones is chance.
      small.imageSmoothingQuality = 'high';
      small.drawImage(video, 0, 0, WIDE, HIGH);
      const { data } = small.getImageData(0, 0, WIDE, HIGH);
      const now = Uint8ClampedArray.from({ length: WIDE * HIGH }, (_, i) => 0.3 * data[4 * i] + 0.59 * data[4 * i + 1] + 0.11 * data[4 * i + 2]);
      const scene = scenes.next(now);
      if (scene === 'new') {
        const name = await keep(await pictureOf(video), at);
        if (name === null) return;
        scenes.keep(now, name);
        onScene(name, at);
      } else if (scene) onScene(scene.again, at);
    } finally {
      busy = false;
    }
  };
  const timer = setInterval(() => void look().catch(() => undefined), LOOK_MS);
  const stop = () => {
    clearInterval(timer);
    track.onended = null;
    track.stop();
    video.srcObject = null;
  };
  track.onended = () => {
    stop();
    onEnded();
  };
  await video.play().catch(() => undefined);
  return { stop };
}

function pictureOf(video: HTMLVideoElement): Promise<Blob> {
  const scale = Math.min(1, MAX_WIDTH / video.videoWidth);
  const canvas = Object.assign(document.createElement('canvas'), { width: Math.round(video.videoWidth * scale), height: Math.round(video.videoHeight * scale) });
  canvas.getContext('2d')?.drawImage(video, 0, 0, canvas.width, canvas.height);
  return new Promise((resolve, reject) => { canvas.toBlob((blob) => (blob ? resolve(blob) : reject(new Error('no picture'))), 'image/jpeg', QUALITY); });
}
