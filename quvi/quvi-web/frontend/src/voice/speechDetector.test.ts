// Purpose: invariant — the detector answers what the original Silero VAD answers for the same sound.
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { expect, it } from 'vitest';
import { FRAME, SpeechDetector } from './speechDetector';

// What onnxruntime 1.32 answered for the original model and voiceLike().
const ORIGINAL = [
  0.0108, 0.0137, 0.0121, 0.0130, 0.0174, 0.0215, 0.0239, 0.0266, 0.4911, 0.4627, 0.2457, 0.1760, 0.3314, 0.5510, 0.5932, 0.4932,
  0.4568, 0.2261, 0.1669, 0.2495, 0.3577, 0.4197, 0.3378, 0.2657, 0.1238, 0.1008, 0.0804, 0.1195, 0.2103, 0.2961, 0.2239, 0.1847,
  0.0550, 0.0319, 0.0991, 0.0633, 0.1623, 0.0679, 0.0372, 0.0636, 0.0267, 0.0224, 0.0180, 0.0241, 0.2002, 0.0528, 0.0203, 0.0035,
  0.0038, 0.0046, 0.0028, 0.0057, 0.0114, 0.0382, 0.0316, 0.0138, 0.0132, 0.0103, 0.0061, 0.0137, 0.0246, 0.1001,
];

// Harmonics under two moving resonances, swelling four times a second: close enough to a voice to move the answer, and nobody's.
function voiceLike(): Float32Array {
  const out = new Float32Array(32_000);
  let phase = 0;
  for (let i = 0; i < out.length; i++) {
    const t = i / 16_000;
    const f0 = 140 + 30 * Math.sin(2 * Math.PI * 2.5 * t);
    phase += (2 * Math.PI * f0) / 16_000;
    if (i < 4096) continue;
    let sum = 0;
    for (let h = 1; h < 25; h++) {
      sum += Math.sin(h * phase) * (Math.exp(-(((h * f0 - 700) / 500) ** 2)) + 0.4 * Math.exp(-(((h * f0 - 1900) / 400) ** 2)));
    }
    out[i] = sum * (0.5 + 0.5 * Math.sin(2 * Math.PI * 4 * t)) * 0.15;
  }
  return out;
}

it('answers as the original model does', () => {
  const file = readFileSync(join(import.meta.dirname, 'speech.bin'));
  const detector = new SpeechDetector(file.buffer.slice(file.byteOffset, file.byteOffset + file.byteLength) as ArrayBuffer);
  const sound = voiceLike();
  ORIGINAL.forEach((expected, i) => {
    expect(detector.next(sound.subarray(i * FRAME, (i + 1) * FRAME))).toBeCloseTo(expected, 2);
  });
});
