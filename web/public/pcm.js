// The microphone as 16 kHz mono sound, in pieces of a tenth of a second: what the speech recognition wants (core/mic.ts).
// A file of its own: it runs next to the page, in the sound thread, and the security rules only allow files of this site.
const RATE = 16000;
const PIECE = RATE / 10;
// The filter that keeps the voice (below 7 kHz) and drops what 16 kHz cannot hold.
const CUT = 0.88;
const REACH = 10;
const FINE = 512;
const kernel = Float32Array.from({ length: (REACH + 2) * FINE + 1 }, (_, i) => {
  const x = i / FINE;
  const window = x >= REACH ? 0 : 0.5 + 0.5 * Math.cos((Math.PI * x) / REACH);
  return (x ? Math.sin(Math.PI * CUT * x) / (Math.PI * x) : CUT) * window;
});

class Pcm extends AudioWorkletProcessor {
  constructor() {
    super();
    this.step = sampleRate / RATE;
    this.wide = Math.max(1, this.step);
    this.reach = Math.ceil(REACH * this.wide);
    this.heard = new Float32Array(16384);
    this.length = this.reach;
    this.at = this.reach;
    this.piece = new Int16Array(PIECE);
    this.filled = 0;
    this.sum = 0;
  }

  process(inputs) {
    const sound = inputs[0]?.[0];
    if (!sound) return true;
    this.heard.set(sound, this.length);
    this.length += sound.length;
    for (; this.at + this.reach < this.length; this.at += this.step) {
      let v = 0;
      const last = Math.floor(this.at + this.reach);
      for (let i = Math.ceil(this.at - this.reach); i <= last; i++) {
        v += this.heard[i] * kernel[Math.round((Math.abs(i - this.at) / this.wide) * FINE)];
      }
      this.push(Math.max(-1, Math.min(1, v / this.wide)));
    }
    const old = Math.floor(this.at) - this.reach - 1;
    if (old > 4096) {
      this.heard.copyWithin(0, old, this.length);
      this.length -= old;
      this.at -= old;
    }
    return true;
  }

  push(v) {
    this.piece[this.filled++] = v * 32767;
    this.sum += v * v;
    if (this.filled < PIECE) return;
    this.port.postMessage({ pcm: this.piece, level: Math.sqrt(this.sum / PIECE) }, [this.piece.buffer]);
    this.piece = new Int16Array(PIECE);
    this.filled = this.sum = 0;
  }
}

registerProcessor('nr-pcm', Pcm);
