// Four syllables a second, each with a vowel and a pitch of its own and a breath of noise before it, and it is nobody's. The page's ear
// takes it for a voice for as long as it lasts. One vowel under an even tone it takes for a voice for a second and a half only, and
// then for no voice also when it starts again.
const spoken = (rate) => {
  const syllable = rate / 4;
  const sound = new Float32Array(32 * syllable);
  let seed = 7;
  const chance = () => (seed = (seed * 16_807) % 2_147_483_647) / 2_147_483_647;
  const near = (hz, at, wide) => Math.exp(-(((hz - at) / wide) ** 2));
  const VOWELS = [[730, 1090, 2440], [270, 2290, 3010], [300, 870, 2240], [530, 1840, 2480], [570, 840, 2410], [440, 1020, 2240]];
  let vowel = VOWELS[0];
  let nextVowel = VOWELS[1];
  let pitch = 120;
  let nextPitch = 120;
  for (let i = 0, phase = 0; i < sound.length; i++) {
    const along = (i % syllable) / syllable;
    if (along === 0) {
      [vowel, nextVowel] = [nextVowel, VOWELS[Math.floor(chance() * VOWELS.length)]];
      [pitch, nextPitch] = [nextPitch, 96 + 48 * chance()];
    }
    const f0 = pitch + (nextPitch - pitch) * along;
    phase += (2 * Math.PI * f0) / rate;
    if (along < 0.3) {
      sound[i] = 0.1 * (chance() - 0.5);
      continue;
    }
    const moved = Math.max(0, (along - 0.4) / 0.6);
    const [first, second, third] = vowel.map((hz, k) => hz + (nextVowel[k] - hz) * moved);
    for (let h = 1; h * f0 < 4500; h++) sound[i] += Math.sin(h * phase) * (near(h * f0, first, 144) + 0.5 * near(h * f0, second, 192) + 0.25 * near(h * f0, third, 264));
    sound[i] *= 0.3 * Math.sin((Math.PI * (along - 0.3)) / 0.7) ** 0.6;
  }
  return sound;
};

const inPage = (spoken) => {
  if (window !== window.top || !navigator.mediaDevices) return;
  const hears = new AudioContext({ sampleRate: 48_000 });
  const into = hears.createMediaStreamDestination();
  const rate = 16_000;
  const said = spoken(rate);
  const loop = hears.createBuffer(1, said.length, rate);
  loop.copyToChannel(said, 0);
  const source = Object.assign(hears.createBufferSource(), { buffer: loop, loop: true });
  const open = hears.createGain();
  open.gain.value = 0;
  source.connect(open).connect(into);
  source.start();
  window.speaks = (on) => { void hears.resume(); open.gain.value = on ? 1 : 0; };
  navigator.mediaDevices.getUserMedia = async () => into.stream.clone();
};
/** A microphone that hears a voice only while the script says so: `window.speaks(true)`. */
export const microphone = `(${inPage})(${spoken})`;

/** A file for the browser's own stand-in microphone: so many seconds of that voice, then silence. */
export function spokenWav(speaks, silent) {
  const rate = 16_000;
  const sound = spoken(rate).subarray(0, Math.round(speaks * rate));
  const pcm = Buffer.alloc(Math.round((speaks + silent) * rate) * 2);
  sound.forEach((v, i) => pcm.writeInt16LE(Math.round(Math.max(-1, Math.min(1, v)) * 32_767), i * 2));
  const head = Buffer.alloc(44);
  head.write('RIFF', 0);
  head.writeUInt32LE(36 + pcm.length, 4);
  head.write('WAVEfmt ', 8);
  [[16, 16, 4], [1, 20, 2], [1, 22, 2], [rate, 24, 4], [rate * 2, 28, 4], [2, 32, 2], [16, 34, 2]].forEach(([value, at, size]) => head.writeUIntLE(value, at, size));
  head.write('data', 36);
  head.writeUInt32LE(pcm.length, 40);
  return Buffer.concat([head, pcm]);
}
