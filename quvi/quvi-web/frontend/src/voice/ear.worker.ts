import { Ear, type Speech } from './ear';

// The ear off the screen's thread. It is told everything it works with, so the policy of this file's response (ConfinedWorkers in
// quring-web), which leaves it no origin and no network, takes nothing from it.

export type ToEar = { weights: ArrayBuffer } | { anew: true } | { otherRoom: true } | { heard: Float32Array; played: Float32Array };
export type FromEar = { ready: true } | { speech: Speech };

const host = self as unknown as { onmessage: ((e: MessageEvent<ToEar>) => void) | null; postMessage: (m: FromEar) => void };
let ear: Ear | null = null;

host.onmessage = ({ data }) => {
  if ('weights' in data) {
    ear = new Ear(data.weights);
    host.postMessage({ ready: true });
    return;
  }
  if ('otherRoom' in data) {
    ear?.otherRoom();
    return;
  }
  const speech = 'anew' in data ? ear?.anew() : ear?.next(data.heard, data.played);
  if (speech) host.postMessage({ speech });
};
