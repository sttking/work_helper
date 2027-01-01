// Purpose: boundary — a capture that gives no sound is said to give none, and the picture that comes along is stopped at once.
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { NoSound, openPcSound } from './pcSound';

vi.mock('../desktop/dictationMic', () => ({ listenTo: async (take: () => Promise<unknown>) => { await take(); return { stop: async () => undefined, drop: () => undefined }; } }));
const track = (over: object = {}) => ({ stop: vi.fn(), readyState: 'live', getSettings: () => ({}), ...over });
const give = (video: object[], audio: object[]) => vi.stubGlobal('navigator', { mediaDevices: { getDisplayMedia: async () => ({ getVideoTracks: () => video, getAudioTracks: () => audio }) } });
let picture: ReturnType<typeof track>;
beforeEach(() => { picture = track(); });
afterEach(() => { expect(picture.stop).toHaveBeenCalled(); vi.unstubAllGlobals(); });

it('says whether the voice is in what it gives', async () => {
  give([picture], [track()]);
  expect((await openPcSound(vi.fn(), vi.fn())).hasOwn).toBe(true);
  give([picture], [track({ getSettings: () => ({ restrictOwnAudio: true }) })]);
  expect((await openPcSound(vi.fn(), vi.fn())).hasOwn).toBe(false);
});

it('refuses a tab shared without its sound, and a track the system has ended', async () => {
  give([picture], []);
  await expect(openPcSound(vi.fn(), vi.fn())).rejects.toBeInstanceOf(NoSound);
  give([picture], [track({ readyState: 'ended' })]);
  await expect(openPcSound(vi.fn(), vi.fn())).rejects.toBeInstanceOf(NoSound);
});
