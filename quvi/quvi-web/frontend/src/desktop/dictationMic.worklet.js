// The microphone as it is, in the browser's audio thread: nothing is lost between two pieces, because the sound is cut only after it left here.

const BATCH = 1024;

class DictationMic extends AudioWorkletProcessor {
  constructor() {
    super();
    this.batch = new Float32Array(BATCH);
    this.filled = 0;
    this.port.onmessage = () => {
      this.port.postMessage({ sound: this.batch.slice(0, this.filled), last: true });
      this.filled = 0;
    };
  }

  process([input]) {
    const mic = input[0];
    if (!mic) return true;
    for (const sample of mic) {
      this.batch[this.filled++] = sample;
      if (this.filled < BATCH) continue;
      this.port.postMessage({ sound: this.batch }, [this.batch.buffer]);
      this.batch = new Float32Array(BATCH);
      this.filled = 0;
    }
    return true;
  }
}

registerProcessor('quring-dictation-mic', DictationMic);
