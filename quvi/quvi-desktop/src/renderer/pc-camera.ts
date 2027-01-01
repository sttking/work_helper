// The camera's small window: tells which cameras there are, or takes one picture and turns the camera off. What it draws is the
// camera's own picture, so the person sees what is seen.
import { cameraNames } from "../core/pcUse";
import { motorTimes, pointsAt, type Points, type Ranges, turnOf } from "../core/cameraMove";
import { visible } from "../core/visible";
import { say } from "../core/i18n";
import type { CameraApi, CameraDone, CameraJob, Photo } from "../shared/camera";
import { byId } from "./dom";

const { quringCamera: api } = window as unknown as { quringCamera: CameraApi };
const wait = (ms: number): Promise<void> => new Promise((go) => setTimeout(go, ms));

/** The light has to be measured by the camera first: its first pictures are dark. */
const LIGHT_MS = 1_000;
/** A motor starts late, and nothing tells when it has arrived. */
const STARTS_MS = 700;
const STILL_MS = 150;
const STILL_FOR = 3;
/** With people walking by, the picture never stands still. */
const TURN_MOST_MS = 6_000;
/** Mean difference of two pictures' greys, of 255, under which nothing turns. */
const STILL_UNDER = 3;

interface Found {
  name: string;
  id: string;
  /** As Chromium calls it: two of one make have the same. */
  label: string;
}

async function cameras(): Promise<Found[]> {
  const found = (await navigator.mediaDevices.enumerateDevices()).filter((d) => d.kind === "videoinput");
  const names = cameraNames(found.map((d, i) => d.label || `${say("use.camera")} ${i + 1}`));
  return found.map((d, i) => ({ name: names[i]!, id: d.deviceId, label: d.label }));
}

function look(video: HTMLVideoElement): Uint8ClampedArray {
  const small = new OffscreenCanvas(64, 36).getContext("2d", { willReadFrequently: true })!;
  small.drawImage(video, 0, 0, 64, 36);
  return small.getImageData(0, 0, 64, 36).data;
}
function same(a: Uint8ClampedArray, b: Uint8ClampedArray): boolean {
  let sum = 0;
  for (let i = 0; i < a.length; i += 4) sum += Math.abs(a[i]! + a[i + 1]! + a[i + 2]! - b[i]! - b[i + 1]! - b[i + 2]!) / 3;
  return sum / (a.length / 4) < STILL_UNDER;
}

/** Until the picture stands still. */
async function arrived(video: HTMLVideoElement): Promise<void> {
  await wait(STARTS_MS);
  let before = look(video);
  for (let still = 0, t = 0; still < STILL_FOR && t < TURN_MOST_MS; t += STILL_MS) {
    await wait(STILL_MS);
    const now = look(video);
    still = same(now, before) ? still + 1 : 0;
    before = now;
  }
}

/** Turns by the camera's motors what Chromium cannot. Undefined: there was nothing for them to do, or this camera has none. */
async function byMotor(video: HTMLVideoElement, label: string, times: ReturnType<typeof motorTimes>): Promise<Photo["motor"]> {
  if (times === null) return undefined;
  byId("doing").textContent = say("camera.turning");
  // The light first: a picture that only grew brighter is no other place.
  await wait(LIGHT_MS);
  const before = look(video);
  const turn = await api.turn(label, times);
  if (turn === null || (Object.keys(turn.turnedFor).length === 0 && turn.failed === null && !turn.notStopped)) return undefined;
  await arrived(video);
  return { ...turn, changed: !same(before, look(video)) };
}

async function photo(job: Extract<CameraJob, { do: "photo" }>): Promise<CameraDone> {
  const found = (await cameras()).find((c) => c.name === job.camera);
  if (!found) return { failed: "gone" };
  // `pan: true` and the others ask for leave to turn it and leave it as it stands; one that cannot turn opens all the same.
  const stream = await navigator.mediaDevices.getUserMedia({
    video: { deviceId: { exact: found.id }, width: { ideal: 1920 }, height: { ideal: 1080 }, pan: true, tilt: true, zoom: true } as MediaTrackConstraints,
  });
  try {
    const video = byId<HTMLVideoElement>("view");
    video.srcObject = stream;
    await video.play();
    const track = stream.getVideoTracks()[0]!;
    const ranges = track.getCapabilities() as Ranges;
    const now = (): Points => track.getSettings() as Points;
    const turn = turnOf(job.move, ranges, now());
    if (Object.keys(turn.set).length > 0) {
      byId("doing").textContent = say("camera.turning");
      await track.applyConstraints({ advanced: [turn.set as MediaTrackConstraintSet] });
      await arrived(video);
    }
    const motor = await byMotor(video, found.label, motorTimes(job.move, turn.cannot));
    const cannot = turn.cannot.filter((a) => a === "zoom" || motor?.turnedFor[a] === undefined);
    await wait(LIGHT_MS);
    const canvas = new OffscreenCanvas(video.videoWidth, video.videoHeight);
    canvas.getContext("2d")!.drawImage(video, 0, 0);
    // The person sees the picture that goes, and not the camera any more.
    video.pause();
    const jpeg = new Uint8Array(await (await canvas.convertToBlob({ type: "image/jpeg", quality: 0.9 })).arrayBuffer());
    return { photo: { jpeg, width: canvas.width, height: canvas.height, points: pointsAt(ranges, now()), cannot, atEnd: turn.atEnd, ...(motor && { motor }) } };
  } finally {
    for (const t of stream.getTracks()) t.stop();
  }
}

async function run(): Promise<void> {
  const job = await api.job();
  if (!job) return;
  if (job.do === "list") return api.done({ names: (await cameras()).map((c) => c.name) });
  byId("camera").textContent = visible(job.camera);
  byId("conversation").textContent = visible(job.conversation) || say("pcFiles.untitled");
  byId("stop").onclick = () => api.stop();
  const done = await photo(job);
  document.body.classList.add("off");
  byId("doing").textContent = say("camera.taken");
  byId("stop").hidden = true;
  api.done(done);
}
run().catch((e: unknown) => api.done({ failed: e instanceof Error ? e.name : "Error" }));
